/**
 * Personal Cloud Sync Worker + Web Viewer for Notepad (com.cikuya.notepad).
 * Storage: Cloudflare D1 (binding: DB)
 * Auth: Authorization: Bearer <SYNC_KEY> (set via `wrangler secret put SYNC_KEY`)
 *
 * Routes:
 *   GET    /            -> Web Viewer HTML (prompts Sync Key via modal popup)
 *   GET    /health      -> Auth check (Bearer key required)
 *   GET    /notes       -> List note metadata (Bearer key required)
 *   GET    /notes/:id   -> Read single note (Bearer key required)
 *   PUT    /notes/:id   -> Save/update note with 409 conflict detection (Bearer key required)
 *   DELETE /notes/:id   -> Soft-delete note (Bearer key required)
 */

const WEB_VIEWER_HTML = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <meta name="theme-color" id="metaThemeColor" content="#f3f3f3" />
  <link rel="icon" href="/favicon.ico?v=2" sizes="16x16 32x32 48x48" />
  <link rel="icon" href="/icon/favicon.svg?v=2" type="image/svg+xml" sizes="any" />
  <link rel="icon" href="/icon/favicon-light-32.png?v=2" type="image/png" sizes="32x32" />
  <link rel="icon" href="/icon/favicon-light-16.png?v=2" type="image/png" sizes="16x16" />
  <link rel="apple-touch-icon" sizes="180x180" href="/apple-touch-icon.png?v=2" />
  <link rel="manifest" href="/site.webmanifest" />
  <title>Notepad</title>
  <style>
    :root {
      --bg-chrome: #f3f3f3;
      --bg-bar: #f9f9f9;
      --bg-editor: #ffffff;
      --bg-surface: #ffffff;
      --bg-hover: rgba(0, 0, 0, 0.055);
      --bg-active: #e6f2fc;
      --border: #e2e2e2;
      --input-border: #cfcfcf;
      --text: #1b1b1b;
      --text-muted: #5c5c5c;
      --text-hint: #8a8a8a;
      --accent: #0067c0;
      --accent-hover: #0055a1;
      --danger: #c42b1c;
      --backdrop: rgba(0, 0, 0, 0.36);
      --shadow: 0 18px 48px rgba(0, 0, 0, 0.22);
      --shadow-sm: 0 8px 24px rgba(0, 0, 0, 0.16);
    }
    html[data-theme="dark"] {
      --bg-chrome: #202020;
      --bg-bar: #2a2a2a;
      --bg-editor: #272727;
      --bg-surface: #2e2e2e;
      --bg-hover: rgba(255, 255, 255, 0.08);
      --bg-active: #1f3b4d;
      --border: #3a3a3a;
      --input-border: #4a4a4a;
      --text: #f3f3f3;
      --text-muted: #b5b5b5;
      --text-hint: #808080;
      --accent: #60cdff;
      --accent-hover: #7ad6ff;
      --danger: #ff99a4;
      --backdrop: rgba(0, 0, 0, 0.62);
      --shadow: 0 18px 48px rgba(0, 0, 0, 0.58);
      --shadow-sm: 0 10px 28px rgba(0, 0, 0, 0.45);
    }
    * { box-sizing: border-box; }
    html, body {
      margin: 0;
      height: 100%;
      font-family: "Segoe UI", -apple-system, BlinkMacSystemFont, Roboto, sans-serif;
      background: var(--bg-chrome);
      color: var(--text);
      overflow: hidden;
    }
    button, input, textarea { font: inherit; color: inherit; }
    .icon {
      width: 16px;
      height: 16px;
      display: block;
      flex-shrink: 0;
      background-color: currentColor;
      -webkit-mask-position: center;
      -webkit-mask-size: contain;
      -webkit-mask-repeat: no-repeat;
      mask-position: center;
      mask-size: contain;
      mask-repeat: no-repeat;
    }
    .icon-menu { -webkit-mask-image: url("/icon/menu.svg"); mask-image: url("/icon/menu.svg"); }
    .icon-refresh { -webkit-mask-image: url("/icon/refresh.svg"); mask-image: url("/icon/refresh.svg"); }
    .icon-key { -webkit-mask-image: url("/icon/key.svg"); mask-image: url("/icon/key.svg"); }
    .icon-sun { -webkit-mask-image: url("/icon/sun.svg"); mask-image: url("/icon/sun.svg"); }
    .icon-moon { -webkit-mask-image: url("/icon/moon.svg"); mask-image: url("/icon/moon.svg"); }
    .app {
      display: flex;
      height: 100%;
      width: 100%;
    }
    /* Sidebar */
    .sidebar {
      width: 276px;
      min-width: 236px;
      background: var(--bg-chrome);
      border-right: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      transition: transform 0.2s ease;
      z-index: 20;
    }
    .sidebar-header {
      height: 48px;
      padding: 0 10px 0 14px;
      display: flex;
      align-items: center;
      justify-content: space-between;
      border-bottom: 1px solid var(--border);
    }
    .brand {
      display: flex;
      align-items: center;
      gap: 9px;
      font-weight: 600;
      font-size: 13.5px;
      letter-spacing: -0.01em;
    }
    .brand-icon {
      width: 22px;
      height: 22px;
      border-radius: 5px;
      display: block;
      flex-shrink: 0;
      box-shadow: 0 2px 6px rgba(180, 120, 0, 0.28);
    }
    .icon-btn {
      background: transparent;
      border: 0;
      border-radius: 6px;
      height: 32px;
      min-width: 32px;
      padding: 0 9px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 5px;
      cursor: pointer;
      color: var(--text);
      font-size: 12.5px;
      transition: background 0.12s ease;
    }
    .icon-btn:hover { background: var(--bg-hover); }
    .icon-btn.primary {
      color: var(--accent);
      font-weight: 600;
    }
    .icon-btn.danger { color: var(--danger); }
    .sidebar-search {
      padding: 9px 10px;
      border-bottom: 1px solid var(--border);
    }
    .input {
      width: 100%;
      height: 34px;
      border: 1px solid var(--input-border);
      border-radius: 6px;
      background: var(--bg-editor);
      padding: 0 10px;
      font-size: 12.5px;
      outline: none;
      transition: border-color 0.12s ease, box-shadow 0.12s ease;
    }
    .input:focus {
      border-color: var(--accent);
      box-shadow: 0 0 0 2px color-mix(in srgb, var(--accent) 20%, transparent);
    }
    .notes-list {
      flex: 1;
      overflow-y: auto;
      padding: 8px;
    }
    .note-item {
      position: relative;
      padding: 10px 12px 10px 14px;
      border-radius: 7px;
      cursor: pointer;
      margin-bottom: 3px;
      border: 1px solid transparent;
      transition: background 0.12s ease, border-color 0.12s ease;
    }
    .note-item:hover { background: var(--bg-hover); }
    .note-item.active {
      background: var(--bg-active);
      border-color: var(--border);
    }
    .note-item.active::before {
      content: "";
      position: absolute;
      left: 4px;
      top: 10px;
      bottom: 10px;
      width: 3px;
      border-radius: 2px;
      background: var(--accent);
    }
    .note-title {
      font-size: 13px;
      font-weight: 600;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }
    .note-meta {
      margin-top: 4px;
      font-size: 11px;
      color: var(--text-muted);
      display: flex;
      justify-content: space-between;
      gap: 8px;
    }
    .empty-list {
      padding: 24px 16px;
      text-align: center;
      color: var(--text-muted);
      font-size: 12.5px;
      line-height: 1.5;
    }
    /* Main area */
    .main {
      flex: 1;
      display: flex;
      flex-direction: column;
      min-width: 0;
      background: var(--bg-editor);
    }
    .toolbar {
      height: 48px;
      background: var(--bg-bar);
      border-bottom: 1px solid var(--border);
      display: flex;
      align-items: center;
      padding: 0 10px;
      gap: 4px;
    }
    .menu-toggle { display: none; }
    .title-input {
      flex: 1;
      min-width: 80px;
      height: 32px;
      border: 1px solid transparent;
      border-radius: 6px;
      background: transparent;
      padding: 0 9px;
      font-size: 13.5px;
      font-weight: 600;
      outline: none;
    }
    .title-input:hover { background: var(--bg-hover); }
    .title-input:focus {
      background: var(--bg-editor);
      border-color: var(--accent);
    }
    .toolbar-divider {
      width: 1px;
      height: 18px;
      background: var(--border);
      margin: 0 3px;
    }
    .editor-wrap {
      flex: 1;
      display: flex;
      min-height: 0;
      position: relative;
    }
    .editor {
      flex: 1;
      width: 100%;
      height: 100%;
      border: 0;
      outline: none;
      resize: none;
      background: var(--bg-editor);
      color: var(--text);
      padding: 16px 20px;
      font-family: Consolas, "Cascadia Mono", ui-monospace, SFMono-Regular, Menlo, monospace;
      font-size: 14.5px;
      line-height: 1.52;
      tab-size: 4;
    }
    .editor::placeholder { color: var(--text-hint); }
    .status-bar {
      height: 30px;
      background: var(--bg-chrome);
      border-top: 1px solid var(--border);
      display: flex;
      align-items: center;
      padding: 0 8px;
      font-size: 11.5px;
      color: var(--text-muted);
      overflow-x: auto;
      white-space: nowrap;
    }
    .status-item {
      padding: 0 10px;
      border-right: 1px solid var(--border);
    }
    .status-item:last-child { border-right: 0; }
    .status-spacer { flex: 1; }
    .status-sync-ok { color: var(--accent); font-weight: 500; }
    .status-sync-err { color: var(--danger); font-weight: 500; }
    /* Modal */
    .modal-backdrop {
      position: fixed;
      inset: 0;
      background: var(--backdrop);
      backdrop-filter: blur(5px);
      display: flex;
      align-items: center;
      justify-content: center;
      z-index: 100;
      padding: 16px;
    }
    .modal-backdrop.hidden { display: none; }
    .modal {
      width: 100%;
      max-width: 400px;
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: 12px;
      box-shadow: var(--shadow);
      padding: 24px 24px 20px;
    }
    .modal h2 {
      margin: 0 0 6px;
      font-size: 17px;
      font-weight: 600;
      display: flex;
      align-items: center;
      gap: 10px;
    }
    .modal p {
      margin: 0 0 16px;
      font-size: 13px;
      color: var(--text-muted);
      line-height: 1.5;
    }
    .field-row {
      display: flex;
      gap: 6px;
      margin-bottom: 11px;
    }
    .field-row .input { height: 38px; font-size: 13.5px; }
    .btn {
      height: 38px;
      padding: 0 15px;
      border-radius: 6px;
      border: 1px solid var(--input-border);
      background: var(--bg-bar);
      color: var(--text);
      font-size: 13px;
      cursor: pointer;
      font-weight: 500;
      transition: background 0.12s ease;
    }
    .btn:hover { background: var(--bg-hover); }
    .btn.primary {
      background: var(--accent);
      border-color: var(--accent);
      color: #ffffff;
    }
    html[data-theme="dark"] .btn.primary { color: #0c1a24; }
    .btn.primary:hover { background: var(--accent-hover); }
    .btn:disabled { opacity: 0.55; cursor: not-allowed; }
    .checkbox-row {
      display: flex;
      align-items: center;
      gap: 8px;
      font-size: 12.5px;
      color: var(--text-muted);
      margin-bottom: 14px;
      cursor: pointer;
      user-select: none;
    }
    .error-msg {
      color: var(--danger);
      font-size: 12px;
      margin-bottom: 10px;
    }
    .error-msg:empty { display: none; }
    .modal-actions {
      display: flex;
      justify-content: flex-end;
      gap: 8px;
      margin-top: 4px;
    }
    .modal-actions.split {
      justify-content: space-between;
      align-items: center;
      gap: 12px;
    }
    .auth-hint {
      font-size: 12px;
      color: var(--text-muted);
      line-height: 1.4;
    }
    .auth-hint code {
      font-family: Consolas, "Cascadia Mono", ui-monospace, SFMono-Regular, Menlo, monospace;
      font-size: 11px;
      background: var(--bg-chrome);
      border: 1px solid var(--border);
      border-radius: 4px;
      padding: 1px 5px;
      color: var(--text);
    }
    .auth-hint a {
      color: var(--accent);
      text-decoration: none;
      font-weight: 500;
    }
    .auth-hint a:hover { text-decoration: underline; }
    .sidebar-overlay {
      display: none;
      position: fixed;
      inset: 0;
      background: rgba(0, 0, 0, 0.36);
      z-index: 15;
    }
    @keyframes popIn {
      from { opacity: 0; transform: scale(0.95); }
      to { opacity: 1; transform: scale(1); }
    }
    @media (max-width: 720px) {
      .menu-toggle { display: inline-flex; }
      .sidebar {
        position: fixed;
        top: 0;
        bottom: 0;
        left: 0;
        transform: translateX(-100%);
      }
      .sidebar.open { transform: translateX(0); }
      .sidebar-overlay.open { display: block; }
      .hide-mobile { display: none; }
    }
  </style>
</head>
<body>
  <div class="sidebar-overlay" id="sidebarOverlay"></div>
  <div class="app">
    <aside class="sidebar" id="sidebar">
      <div class="sidebar-header">
        <div class="brand">
          <img class="brand-icon" src="/icon/brand.svg" alt="" width="22" height="22" />
          <span>Notepad</span>
        </div>
        <button class="icon-btn primary" id="btnNew" title="New note">+ New</button>
      </div>
      <div class="sidebar-search">
        <input class="input" id="searchInput" type="search" placeholder="Filter notes…" />
      </div>
      <div class="notes-list" id="notesList"></div>
    </aside>

    <main class="main">
      <header class="toolbar">
        <button class="icon-btn menu-toggle" id="btnMenu" title="Notes list" aria-label="Notes list">
          <span class="icon icon-menu" aria-hidden="true"></span>
        </button>
        <input class="title-input" id="titleInput" type="text" placeholder="Untitled" maxlength="64" />
        <button class="icon-btn" id="btnRefresh" title="Refresh from cloud" aria-label="Refresh">
          <span class="icon icon-refresh" aria-hidden="true"></span>
        </button>
        <button class="icon-btn primary" id="btnSave" title="Save (Ctrl+S)">Save</button>
        <button class="icon-btn danger" id="btnDelete" title="Delete note from cloud">Delete</button>
        <span class="toolbar-divider"></span>
        <button class="icon-btn" id="btnTheme" title="Toggle light/dark theme" aria-label="Toggle theme">
          <span class="icon icon-moon" id="themeIcon" aria-hidden="true"></span>
        </button>
        <button class="icon-btn" id="btnLock" title="Lock & clear Sync Key" aria-label="Lock">
          <span class="icon icon-key" aria-hidden="true"></span>
        </button>
      </header>

      <div class="editor-wrap">
        <textarea class="editor" id="editor" spellcheck="false" placeholder="Start typing…"></textarea>
      </div>

      <footer class="status-bar">
        <span class="status-item" id="stLnCol">Ln 1, Col 1</span>
        <span class="status-item" id="stChars">0 chars</span>
        <span class="status-spacer"></span>
        <span class="status-item hide-mobile" id="stLineEnding">CRLF</span>
        <span class="status-item hide-mobile" id="stEncoding">UTF-8</span>
        <span class="status-item" id="stSync">Locked</span>
      </footer>
    </main>
  </div>

  <!-- Credential Login Popup -->
  <div class="modal-backdrop" id="authModal">
    <div class="modal" role="dialog" aria-modal="true" aria-labelledby="authTitle">
      <h2 id="authTitle"><img class="brand-icon" src="/icon/brand.svg" alt="" width="22" height="22" /> Notepad Cloud</h2>
      <p>Enter your <strong>Sync Key</strong> to access and sync your notes.</p>
      <form id="authForm" autocomplete="off">
        <div class="field-row">
          <input class="input" id="keyInput" type="password" autocomplete="new-password" placeholder="Enter your Sync Key" required />
          <button type="button" class="btn" id="btnToggleKey">Show</button>
        </div>
        <label class="checkbox-row">
          <input type="checkbox" id="rememberKey" checked />
          <span>Keep unlocked in this browser</span>
        </label>
        <div class="error-msg" id="authError"></div>
        <div class="modal-actions split">
          <span class="auth-hint">Set via <code>SYNC_KEY</code> · <a href="https://github.com/cikuya007/notepad/blob/main/cloudflare-worker/README.md" target="_blank" rel="noopener noreferrer">Setup guide</a></span>
          <button type="submit" class="btn primary" id="btnUnlock">Unlock</button>
        </div>
      </form>
    </div>
  </div>

  <!-- Conflict Popup -->
  <div class="modal-backdrop hidden" id="conflictModal">
    <div class="modal" role="dialog" aria-modal="true">
      <h2>Sync Conflict</h2>
      <p id="conflictMsg">This note was modified on another device. Choose which version to keep.</p>
      <div class="modal-actions">
        <button type="button" class="btn" id="btnKeepLocal">Keep local</button>
        <button type="button" class="btn primary" id="btnUseCloud">Use cloud</button>
      </div>
    </div>
  </div>

  <script>
    (() => {
      const STORAGE_KEY = "cikuya_notepad_sync_key";
      const THEME_KEY = "cikuya_notepad_theme";
      const AUTO_TITLE_MAX = 28;
      const AUTO_SAVE_MS = 1500;
      const AUTO_PULL_MIN_MS = 5000;

      const $ = (id) => document.getElementById(id);
      const state = {
        key: "",
        notes: [],
        activeId: null,
        title: "Untitled",
        hasCustomTitle: false,
        encoding: "UTF-8",
        lineEnding: "CRLF",
        lastSyncedAt: 0,
        updatedAt: 0,
        dirty: false,
        saving: false,
        autoPulling: false,
        lastAutoPullMs: 0,
        saveTimer: null,
        conflictRemote: null,
      };

      // Theme setup: follow system theme (including live device changes); toggle button switches temporarily
      const themeMedia = window.matchMedia ? window.matchMedia("(prefers-color-scheme: dark)") : null;
      function applyTheme(mode) {
        document.documentElement.setAttribute("data-theme", mode);
        $("themeIcon").className = "icon " + (mode === "dark" ? "icon-sun" : "icon-moon");
        const metaTheme = $("metaThemeColor");
        if (metaTheme) metaTheme.setAttribute("content", mode === "dark" ? "#202020" : "#f3f3f3");
      }
      localStorage.removeItem(THEME_KEY);
      applyTheme(themeMedia && themeMedia.matches ? "dark" : "light");
      if (themeMedia) {
        const onSystemThemeChange = (e) => applyTheme(e.matches ? "dark" : "light");
        if (themeMedia.addEventListener) {
          themeMedia.addEventListener("change", onSystemThemeChange);
        } else if (themeMedia.addListener) {
          themeMedia.addListener(onSystemThemeChange);
        }
      }
      $("btnTheme").addEventListener("click", () => {
        const cur = document.documentElement.getAttribute("data-theme");
        applyTheme(cur === "dark" ? "light" : "dark");
      });

      function deriveTitle(text) {
        const lines = (text || "").split(/\\r?\\n/);
        for (const raw of lines) {
          const clean = raw.replace(/\\s+/g, " ").trim();
          if (clean) {
            return clean.length <= AUTO_TITLE_MAX
              ? clean
              : clean.slice(0, AUTO_TITLE_MAX - 1).trimEnd() + "…";
          }
        }
        return "Untitled";
      }

      function setStatus(text, kind) {
        const el = $("stSync");
        el.textContent = text;
        el.className = "status-item" + (kind === "ok" ? " status-sync-ok" : kind === "err" ? " status-sync-err" : "");
      }

      function formatDate(ms) {
        if (!ms) return "";
        const d = new Date(ms);
        return d.toLocaleString(undefined, { day: "2-digit", month: "short", hour: "2-digit", minute: "2-digit" });
      }

      function updateCursorStatus() {
        const ed = $("editor");
        const val = ed.value;
        const pos = ed.selectionStart || 0;
        const before = val.slice(0, pos);
        const lines = before.split("\\n");
        $("stLnCol").textContent = "Ln " + lines.length + ", Col " + (lines[lines.length - 1].length + 1);
        $("stChars").textContent = val.length + " chars";
        $("stLineEnding").textContent = state.lineEnding;
        $("stEncoding").textContent = state.encoding;
      }

      function clearSavedKey() {
        localStorage.removeItem(STORAGE_KEY);
        sessionStorage.removeItem(STORAGE_KEY);
        state.key = "";
      }

      function resetKeyInputField() {
        const inp = $("keyInput");
        inp.value = "";
        inp.type = "password";
        $("btnToggleKey").textContent = "Show";
      }

      function openAuthModal(msg = "") {
        resetKeyInputField();
        $("authError").textContent = msg;
        $("authModal").classList.remove("hidden");
        setStatus("Locked", "");
        setTimeout(() => $("keyInput").focus(), 40);
      }

      function closeAuthModal() {
        $("authModal").classList.add("hidden");
        $("authError").textContent = "";
      }

      async function api(path, options = {}) {
        const res = await fetch(path, {
          ...options,
          headers: {
            "Authorization": "Bearer " + state.key,
            "Content-Type": "application/json",
            ...(options.headers || {}),
          },
        });
        if (res.status === 401) {
          clearSavedKey();
          openAuthModal("Invalid or updated Sync Key. Please enter it again.");
          throw new Error("Unauthorized");
        }
        return res;
      }

      function renderNotesList() {
        const filter = $("searchInput").value.trim().toLowerCase();
        const container = $("notesList");
        container.innerHTML = "";
        const filtered = state.notes.filter((n) => !filter || (n.title || "").toLowerCase().includes(filter));
        if (!filtered.length) {
          const empty = document.createElement("div");
          empty.className = "empty-list";
          empty.textContent = filter ? "No matching notes." : "No notes in cloud yet. Click + New to start.";
          container.appendChild(empty);
          return;
        }
        for (const n of filtered) {
          const item = document.createElement("div");
          item.className = "note-item" + (n.id === state.activeId ? " active" : "");
          const title = document.createElement("div");
          title.className = "note-title";
          title.textContent = n.title || "Untitled";
          const meta = document.createElement("div");
          meta.className = "note-meta";
          const c = document.createElement("span");
          c.textContent = (n.charCount || 0) + " chars";
          const t = document.createElement("span");
          t.textContent = formatDate(n.updatedAt);
          meta.append(c, t);
          item.append(title, meta);
          item.addEventListener("click", () => {
            openNote(n.id);
            closeMobileSidebar();
          });
          container.appendChild(item);
        }
      }

      async function loadNotesList(selectFirst = false) {
        try {
          setStatus("Syncing…", "");
          const res = await api("/notes");
          if (!res.ok) throw new Error("HTTP " + res.status);
          const data = await res.json();
          state.notes = data.notes || [];
          renderNotesList();
          setStatus("Synced", "ok");
          if (selectFirst && !state.activeId) {
            if (state.notes.length > 0) {
              await openNote(state.notes[0].id);
            } else {
              newNote();
            }
          }
          return true;
        } catch (err) {
          if (err.message !== "Unauthorized") setStatus("Sync error", "err");
          return false;
        }
      }

      async function openNote(id) {
        if (state.dirty && state.activeId && state.activeId !== id) {
          await saveActiveNote(false);
        }
        try {
          setStatus("Loading…", "");
          const res = await api("/notes/" + encodeURIComponent(id));
          if (!res.ok) throw new Error("HTTP " + res.status);
          const note = await res.json();
          const content = (note.content || "").replace(/\\r\\n/g, "\\n");
          state.activeId = note.id;
          state.title = note.title || "Untitled";
          state.encoding = note.encoding || "UTF-8";
          state.lineEnding = note.lineEnding || "CRLF";
          state.updatedAt = note.updatedAt || 0;
          state.lastSyncedAt = note.updatedAt || 0;
          state.hasCustomTitle = state.title !== "Untitled" && state.title !== deriveTitle(content);
          state.dirty = false;
          $("titleInput").value = state.title;
          $("editor").value = content;
          updateCursorStatus();
          renderNotesList();
          setStatus("Synced", "ok");
        } catch (err) {
          if (err.message !== "Unauthorized") setStatus("Sync error", "err");
        }
      }

      function newNote() {
        clearTimeout(state.saveTimer);
        state.activeId = crypto.randomUUID ? crypto.randomUUID() : ("note-" + Date.now() + "-" + Math.random().toString(16).slice(2, 8));
        state.title = "Untitled";
        state.hasCustomTitle = false;
        state.encoding = "UTF-8";
        state.lineEnding = "CRLF";
        state.updatedAt = 0;
        state.lastSyncedAt = 0;
        state.dirty = false;
        $("titleInput").value = "Untitled";
        $("editor").value = "";
        updateCursorStatus();
        renderNotesList();
        $("editor").focus();
        setStatus("New note", "");
        closeMobileSidebar();
      }

      function scheduleAutoSave() {
        clearTimeout(state.saveTimer);
        state.saveTimer = setTimeout(() => {
          if (state.dirty && state.key && ($("editor").value.length > 0 || state.lastSyncedAt > 0)) {
            saveActiveNote(false);
          }
        }, AUTO_SAVE_MS);
      }

      async function saveActiveNote(force = false) {
        clearTimeout(state.saveTimer);
        if (!state.activeId) newNote();
        const content = $("editor").value;
        const title = ($("titleInput").value || "").trim() || deriveTitle(content);
        const now = Date.now();
        state.title = title;
        state.updatedAt = now;
        state.saving = true;
        try {
          setStatus("Saving…", "");
          const res = await api("/notes/" + encodeURIComponent(state.activeId), {
            method: "PUT",
            body: JSON.stringify({
              title,
              content,
              encoding: state.encoding,
              lineEnding: state.lineEnding,
              updatedAt: now,
              lastSyncedAt: state.lastSyncedAt,
              force,
            }),
          });
          if (res.status === 409) {
            const payload = await res.json();
            state.conflictRemote = payload.remote;
            $("conflictMsg").textContent = '"' + title + '" was modified on another device. Which version do you want to keep?';
            $("conflictModal").classList.remove("hidden");
            setStatus("Conflict", "err");
            return false;
          }
          if (!res.ok) throw new Error("HTTP " + res.status);
          const data = await res.json();
          state.lastSyncedAt = data.updatedAt || now;
          state.updatedAt = state.lastSyncedAt;
          state.dirty = false;
          setStatus("Synced", "ok");
          await loadNotesList(false);
          return true;
        } catch (err) {
          if (err.message !== "Unauthorized") setStatus("Sync error", "err");
          return false;
        } finally {
          state.saving = false;
        }
      }

      async function deleteActiveNote() {
        if (!state.activeId) return;
        const label = state.title || "Untitled";
        if (!confirm('Delete "' + label + '" from Cloudflare?')) return;
        try {
          clearTimeout(state.saveTimer);
          setStatus("Deleting…", "");
          if (state.lastSyncedAt > 0) {
            const res = await api("/notes/" + encodeURIComponent(state.activeId), { method: "DELETE" });
            if (!res.ok) throw new Error("HTTP " + res.status);
          }
          state.activeId = null;
          state.dirty = false;
          await loadNotesList(true);
        } catch (err) {
          if (err.message !== "Unauthorized") setStatus("Delete error", "err");
        }
      }

      // Auth events
      $("authForm").addEventListener("submit", async (e) => {
        e.preventDefault();
        const candidate = $("keyInput").value.trim();
        if (!candidate) return;
        $("btnUnlock").disabled = true;
        $("authError").textContent = "Verifying Sync Key…";
        try {
          const res = await fetch("/health", {
            headers: { "Authorization": "Bearer " + candidate },
          });
          if (!res.ok) {
            $("authError").textContent = res.status === 401 ? "Invalid Sync Key." : ("Server error (" + res.status + ")");
            return;
          }
          state.key = candidate;
          if ($("rememberKey").checked) {
            localStorage.setItem(STORAGE_KEY, candidate);
            sessionStorage.removeItem(STORAGE_KEY);
          } else {
            // Do not persist to localStorage when unchecked
            localStorage.removeItem(STORAGE_KEY);
            sessionStorage.removeItem(STORAGE_KEY);
          }
          resetKeyInputField();
          closeAuthModal();
          await loadNotesList(true);
        } catch {
          $("authError").textContent = "Network error. Please try again.";
        } finally {
          $("btnUnlock").disabled = false;
        }
      });

      $("btnToggleKey").addEventListener("click", () => {
        const inp = $("keyInput");
        const isPw = inp.type === "password";
        inp.type = isPw ? "text" : "password";
        $("btnToggleKey").textContent = isPw ? "Hide" : "Show";
      });

      // Explicit Lock: always clear any stored key so the user must re-enter it
      $("btnLock").addEventListener("click", () => {
        clearTimeout(state.saveTimer);
        clearSavedKey();
        state.notes = [];
        state.activeId = null;
        state.title = "Untitled";
        state.dirty = false;
        $("notesList").innerHTML = "";
        $("editor").value = "";
        $("titleInput").value = "";
        $("rememberKey").checked = true;
        openAuthModal("");
      });

      $("btnKeepLocal").addEventListener("click", async () => {
        $("conflictModal").classList.add("hidden");
        state.conflictRemote = null;
        await saveActiveNote(true);
      });
      $("btnUseCloud").addEventListener("click", () => {
        $("conflictModal").classList.add("hidden");
        const r = state.conflictRemote;
        state.conflictRemote = null;
        if (!r) return;
        const content = (r.content || "").replace(/\\r\\n/g, "\\n");
        state.title = r.title || "Untitled";
        state.encoding = r.encoding || "UTF-8";
        state.lineEnding = r.lineEnding || "CRLF";
        state.updatedAt = r.updatedAt || 0;
        state.lastSyncedAt = r.updatedAt || 0;
        state.dirty = false;
        $("titleInput").value = state.title;
        $("editor").value = content;
        updateCursorStatus();
        setStatus("Synced", "ok");
      });

      $("btnNew").addEventListener("click", newNote);
      $("btnSave").addEventListener("click", () => saveActiveNote(false));
      $("btnRefresh").addEventListener("click", () => loadNotesList(false));
      $("btnDelete").addEventListener("click", deleteActiveNote);
      $("searchInput").addEventListener("input", renderNotesList);

      $("titleInput").addEventListener("input", () => {
        state.title = $("titleInput").value;
        state.hasCustomTitle = state.title.trim().length > 0;
        state.dirty = true;
        setStatus("Unsaved", "");
        scheduleAutoSave();
      });

      $("editor").addEventListener("input", () => {
        const val = $("editor").value;
        if (!state.hasCustomTitle) {
          const derived = deriveTitle(val);
          state.title = derived;
          $("titleInput").value = derived;
        }
        state.dirty = true;
        setStatus("Unsaved", "");
        updateCursorStatus();
        scheduleAutoSave();
      });
      $("editor").addEventListener("keyup", updateCursorStatus);
      $("editor").addEventListener("click", updateCursorStatus);

      async function autoPullOnFocus() {
        if (!state.key || state.dirty || state.saving || state.autoPulling) return;
        if (!$("authModal").classList.contains("hidden")) return;
        if (!$("conflictModal").classList.contains("hidden")) return;
        const now = Date.now();
        if (now - state.lastAutoPullMs < AUTO_PULL_MIN_MS) return;

        state.autoPulling = true;
        state.lastAutoPullMs = now;
        try {
          const listRes = await api("/notes");
          if (!listRes.ok) return;
          const listData = await listRes.json();
          state.notes = listData.notes || [];
          renderNotesList();

          if (!state.activeId || state.dirty || state.saving || state.lastSyncedAt <= 0) return;
          const summary = state.notes.find((n) => n.id === state.activeId);
          if (!summary || (summary.updatedAt || 0) <= state.lastSyncedAt) return;

          const activeIdSnap = state.activeId;
          const contentSnap = $("editor").value;
          const titleSnap = $("titleInput").value;
          const syncedSnap = state.lastSyncedAt;

          const noteRes = await api("/notes/" + encodeURIComponent(activeIdSnap));
          if (!noteRes.ok) return;
          const note = await noteRes.json();

          if (
            state.activeId !== activeIdSnap ||
            state.dirty ||
            state.saving ||
            state.lastSyncedAt !== syncedSnap ||
            $("editor").value !== contentSnap ||
            $("titleInput").value !== titleSnap
          ) {
            return;
          }
          if ((note.updatedAt || 0) <= syncedSnap) return;

          const nextContent = (note.content || "").replace(/\\r\\n/g, "\\n");
          const nextTitle = note.title || "Untitled";
          const editor = $("editor");
          const selStart = Math.min(editor.selectionStart || 0, nextContent.length);
          const selEnd = Math.min(editor.selectionEnd || 0, nextContent.length);
          state.title = nextTitle;
          state.encoding = note.encoding || "UTF-8";
          state.lineEnding = note.lineEnding || "CRLF";
          state.updatedAt = note.updatedAt || 0;
          state.lastSyncedAt = note.updatedAt || 0;
          state.hasCustomTitle = nextTitle !== "Untitled" && nextTitle !== deriveTitle(nextContent);
          $("titleInput").value = nextTitle;
          editor.value = nextContent;
          if (document.activeElement === editor) {
            editor.setSelectionRange(selStart, selEnd);
          }
          updateCursorStatus();
          setStatus("Synced", "ok");
        } catch (_) {
          // Silent background refresh failure
        } finally {
          state.autoPulling = false;
        }
      }

      document.addEventListener("visibilitychange", () => {
        if (document.visibilityState === "visible") {
          autoPullOnFocus();
        }
      });
      window.addEventListener("focus", autoPullOnFocus);

      window.addEventListener("keydown", (e) => {
        if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "s") {
          e.preventDefault();
          if (state.key) saveActiveNote(false);
        }
      });

      function closeMobileSidebar() {
        $("sidebar").classList.remove("open");
        $("sidebarOverlay").classList.remove("open");
      }
      $("btnMenu").addEventListener("click", () => {
        $("sidebar").classList.toggle("open");
        $("sidebarOverlay").classList.toggle("open");
      });
      $("sidebarOverlay").addEventListener("click", closeMobileSidebar);

      // Boot: stays unlocked only while key remains in localStorage (cleared by Lock icon or clearing browser data)
      const storedKey = localStorage.getItem(STORAGE_KEY);
      if (storedKey) {
        state.key = storedKey;
        closeAuthModal();
        loadNotesList(true);
      } else {
        openAuthModal("");
      }
    })();
  </script>
</body>
</html>`;

const MAX_BODY_BYTES = 2 * 1024 * 1024;
const ALLOWED_ENCODINGS = new Set(["UTF-8", "UTF-16 LE", "ISO-8859-1"]);

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      "Strict-Transport-Security": "max-age=31536000; includeSubDomains",
    },
  });
}

async function timingSafeEqual(a, b) {
  const enc = new TextEncoder();
  const [ah, bh] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(a)),
    crypto.subtle.digest("SHA-256", enc.encode(b)),
  ]);
  const ab = new Uint8Array(ah);
  const bb = new Uint8Array(bh);
  let diff = 0;
  for (let i = 0; i < ab.length; i++) {
    diff |= ab[i] ^ bb[i];
  }
  return diff === 0 && a.length === b.length;
}

async function isAuthorized(request, env) {
  const secret = env.SYNC_KEY || "";
  if (!secret) return false;
  const authHeader = request.headers.get("Authorization") || "";
  if (!authHeader.startsWith("Bearer ")) return false;
  const token = authHeader.slice(7).trim();
  return token.length > 0 && (await timingSafeEqual(token, secret));
}

function sanitizeId(raw) {
  if (!raw || raw.length > 128) return null;
  if (!/^[a-zA-Z0-9._-]+$/.test(raw)) return null;
  return raw;
}

const ASSET_CONTENT_TYPES = {
  svg: "image/svg+xml; charset=utf-8",
  png: "image/png",
  ico: "image/x-icon",
  webmanifest: "application/manifest+json; charset=utf-8",
};

const ROOT_ASSET_ALIASES = {
  "/favicon.ico": "favicon.ico",
  "/apple-touch-icon.png": "apple-touch-icon.png",
  "/site.webmanifest": "site.webmanifest",
};

async function serveAsset(request, env, fileName) {
  if (!/^[a-zA-Z0-9._-]+\.(svg|png|ico|webmanifest)$/.test(fileName)) {
    return json({ error: "Not found" }, 404);
  }
  if (!env.ASSETS) {
    return json({ error: "ASSETS binding is not configured on Worker" }, 404);
  }
  const assetUrl = new URL("/" + fileName, request.url);
  const assetRes = await env.ASSETS.fetch(new Request(assetUrl.toString(), { method: request.method, headers: request.headers }));
  if (!assetRes.ok && assetRes.status !== 304) {
    return json({ error: "Icon not found" }, 404);
  }
  const ext = fileName.slice(fileName.lastIndexOf(".") + 1).toLowerCase();
  const headers = new Headers(assetRes.headers);
  if (ASSET_CONTENT_TYPES[ext]) {
    headers.set("Content-Type", ASSET_CONTENT_TYPES[ext]);
  }
  headers.set("Cache-Control", "public, max-age=86400");
  headers.set("X-Content-Type-Options", "nosniff");
  return new Response(assetRes.body, {
    status: assetRes.status,
    headers,
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    // Serve Web Viewer shell (no secrets or note data embedded; key modal unlocks API)
    if (request.method === "GET" && (path === "/" || path === "/index.html")) {
      return new Response(WEB_VIEWER_HTML, {
        status: 200,
        headers: {
          "Content-Type": "text/html; charset=utf-8",
          "Cache-Control": "no-store",
          "X-Content-Type-Options": "nosniff",
          "X-Frame-Options": "DENY",
          "Referrer-Policy": "no-referrer",
          "Strict-Transport-Security": "max-age=31536000; includeSubDomains",
          "Content-Security-Policy": "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
        },
      });
    }

    // Serve static icons & manifest from ./icon via Cloudflare Workers Assets binding
    if (request.method === "GET" || request.method === "HEAD") {
      if (ROOT_ASSET_ALIASES[path]) {
        return serveAsset(request, env, ROOT_ASSET_ALIASES[path]);
      }
      if (path.startsWith("/icon/")) {
        return serveAsset(request, env, path.slice("/icon/".length));
      }
    }

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204 });
    }

    if (!env.SYNC_KEY) {
      return json({ error: "SYNC_KEY secret is not configured on Worker" }, 500);
    }

    if (!(await isAuthorized(request, env))) {
      return json({ error: "Unauthorized" }, 401);
    }

    try {
      // GET /health
      if (request.method === "GET" && path === "/health") {
        return json({ ok: true, serverTime: Date.now() });
      }

      // GET /notes - list metadata sorted by updated_at DESC
      if (request.method === "GET" && path === "/notes") {
        const result = await env.DB.prepare(
          `SELECT id, title, encoding, line_ending, updated_at, LENGTH(content) AS char_count
           FROM notes
           WHERE deleted = 0
           ORDER BY updated_at DESC
           LIMIT 200`,
        ).all();

        const notes = (result.results || []).map((row) => ({
          id: row.id,
          title: row.title,
          encoding: row.encoding,
          lineEnding: row.line_ending,
          updatedAt: row.updated_at,
          charCount: row.char_count ?? 0,
        }));
        return json({ notes, serverTime: Date.now() });
      }

      // Routes for /notes/:id
      const match = path.match(/^\/notes\/([^/]+)$/);
      if (match) {
        const id = sanitizeId(decodeURIComponent(match[1]));
        if (!id) {
          return json({ error: "Invalid note id" }, 400);
        }

        // GET /notes/:id
        if (request.method === "GET") {
          const row = await env.DB.prepare(
            `SELECT id, title, content, encoding, line_ending, updated_at
             FROM notes
             WHERE id = ? AND deleted = 0`,
          )
            .bind(id)
            .first();

          if (!row) {
            return json({ error: "Note not found" }, 404);
          }

          return json({
            id: row.id,
            title: row.title,
            content: row.content,
            encoding: row.encoding,
            lineEnding: row.line_ending,
            updatedAt: row.updated_at,
          });
        }

        // PUT /notes/:id
        if (request.method === "PUT") {
          const contentLenHeader = Number(request.headers.get("Content-Length") || 0);
          if (contentLenHeader > MAX_BODY_BYTES) {
            return json({ error: "Request body exceeds 2 MB limit" }, 413);
          }
          const rawBody = await request.text();
          if (new TextEncoder().encode(rawBody).byteLength > MAX_BODY_BYTES) {
            return json({ error: "Request body exceeds 2 MB limit" }, 413);
          }
          let body;
          try {
            body = JSON.parse(rawBody);
          } catch {
            return json({ error: "Invalid JSON body" }, 400);
          }

          const title = String(body.title ?? "Untitled").slice(0, 200) || "Untitled";
          const content = String(body.content ?? "");
          const encodingRaw = String(body.encoding ?? "UTF-8");
          const encoding = ALLOWED_ENCODINGS.has(encodingRaw) ? encodingRaw : "UTF-8";
          const lineEnding = body.lineEnding === "LF" ? "LF" : "CRLF";
          const force = Boolean(body.force);
          const lastSyncedAt = Number.isFinite(body.lastSyncedAt) ? Math.floor(body.lastSyncedAt) : 0;

          const existing = await env.DB.prepare(
            `SELECT id, title, content, encoding, line_ending, updated_at, deleted
             FROM notes
             WHERE id = ?`,
          )
            .bind(id)
            .first();

          if (existing && existing.deleted === 1 && !force) {
            return json({ error: "Note was deleted on another device" }, 410);
          }

          if (existing && existing.deleted === 0 && !force && lastSyncedAt > 0 && existing.updated_at > lastSyncedAt && existing.content !== content) {
            return json(
              {
                error: "Conflict",
                remote: {
                  id: existing.id,
                  title: existing.title,
                  content: existing.content,
                  encoding: existing.encoding,
                  lineEnding: existing.line_ending,
                  updatedAt: existing.updated_at,
                },
              },
              409,
            );
          }

          // Always use authoritative server time so skewed client clocks cannot poison updated_at.
          const savedAt = Date.now();

          await env.DB.prepare(
            `INSERT INTO notes (id, title, content, encoding, line_ending, updated_at, deleted)
             VALUES (?, ?, ?, ?, ?, ?, 0)
             ON CONFLICT(id) DO UPDATE SET
               title = excluded.title,
               content = excluded.content,
               encoding = excluded.encoding,
               line_ending = excluded.line_ending,
               updated_at = excluded.updated_at,
               deleted = 0`,
          )
            .bind(id, title, content, encoding, lineEnding, savedAt)
            .run();

          return json({ ok: true, id, updatedAt: savedAt });
        }

        // DELETE /notes/:id (soft delete)
        if (request.method === "DELETE") {
          await env.DB.prepare(`UPDATE notes SET deleted = 1, updated_at = ? WHERE id = ?`).bind(Date.now(), id).run();
          return json({ ok: true, id });
        }
      }

      return json({ error: "Not found" }, 404);
    } catch {
      return json({ error: "Internal server error" }, 500);
    }
  },
};
