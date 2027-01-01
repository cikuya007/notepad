package com.cikuya.notepad

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.TextWatcher
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.util.TypedValue
import android.view.ActionMode
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import com.cikuya.notepad.core.LineEnding
import com.cikuya.notepad.core.MatchRange
import com.cikuya.notepad.core.SearchEngine
import com.cikuya.notepad.core.TextMetrics
import com.cikuya.notepad.data.AppThemeMode
import com.cikuya.notepad.data.EditorFontFamily
import com.cikuya.notepad.data.SecureSyncStore
import com.cikuya.notepad.data.SessionStore
import com.cikuya.notepad.data.SettingsStore
import com.cikuya.notepad.databinding.ActivityMainBinding
import com.cikuya.notepad.databinding.DialogCloudSyncBinding
import com.cikuya.notepad.databinding.DialogFontBinding
import com.cikuya.notepad.databinding.DialogGotoLineBinding
import com.cikuya.notepad.model.NotepadTab
import com.cikuya.notepad.model.TextEncoding
import com.cikuya.notepad.sync.CloudNoteDetail
import com.cikuya.notepad.sync.CloudNoteSummary
import com.cikuya.notepad.sync.CloudSyncClient
import com.cikuya.notepad.sync.SyncResult
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private class SearchHighlightSpan(private val bgColor: Int) : CharacterStyle(), UpdateAppearance {
        override fun updateDrawState(tp: TextPaint) {
            tp.bgColor = bgColor
        }
    }

    private sealed class PendingAfterSave {
        data object None : PendingAfterSave()
        data class CloseTab(val tabId: String) : PendingAfterSave()
        data object ExitApp : PendingAfterSave()
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsStore
    private lateinit var sessionStore: SessionStore
    private lateinit var syncStore: SecureSyncStore

    private val syncExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var syncStatusLabel: String = ""
    private var isAutoPullInFlight = false
    private var lastAutoPullElapsedMs = -AUTO_PULL_MIN_INTERVAL_MS
    private var isAuthExpired = false
    private var hasPromptedAuthThisSession = false
    private var isCloudSyncDialogShowing = false
    private val autoSyncRunnable = Runnable {
        if (!isAuthExpired && tabs.isNotEmpty()) {
            val tab = activeTab()
            val creds = syncStore.getCredentials()
            if (creds != null && creds.autoSync && tab.isCloudDirty &&
                (tab.content.isNotEmpty() || tab.cloudId != null)
            ) {
                pushTabToCloud(tab, force = false, silent = true)
            }
        }
    }

    private val tabs = mutableListOf<NotepadTab>()
    private var activeTabIndex = 0
    private var pendingAfterSave: PendingAfterSave = PendingAfterSave.None

    private var isProgrammaticEdit = false
    private var previousEditorText = ""

    private var searchMatches: List<MatchRange> = emptyList()
    private var currentMatchIndex = -1
    private var isReplaceRowVisible = false

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistablePermission(uri, writeAccess = true)
            openUri(uri)
        }
    }

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistablePermission(uri, writeAccess = true)
            saveActiveTabToUri(uri, isSaveAs = true)
        } else {
            pendingAfterSave = PendingAfterSave.None
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = SettingsStore(this)
        applyThemeMode(settings.themeMode)
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionStore = SessionStore(this)
        syncStore = SecureSyncStore(this)
        syncStatusLabel = getString(
            if (syncStore.isConfigured) R.string.cloud_synced else R.string.cloud_local
        )

        setupWindowInsets()
        setupListeners()
        setupBackHandling()

        restoreSessionOrCreateInitialTab()
        applyEditorAppearance()
        applyStatusBarVisibility()
        bindActiveTabToEditor(restoreScroll = true)
        renderTabs()
        updateUndoRedoButtons()

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        pullActiveTabOnResume()
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(autoSyncRunnable)
        syncActiveTabFromEditor()
        sessionStore.save(tabs, activeTabIndex)
        val creds = syncStore.getCredentials()
        if (!isAuthExpired && creds != null && creds.autoSync && tabs.isNotEmpty()) {
            val tab = activeTab()
            if (tab.isCloudDirty && (tab.content.isNotEmpty() || tab.cloudId != null)) {
                pushTabToCloud(tab, force = false, silent = true)
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        syncExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (binding.findReplaceBar.isVisible) {
                        hideFindReplaceBar()
                        return
                    }
                    syncActiveTabFromEditor()
                    val dirtyTab = tabs.firstOrNull { it.isDirty }
                    if (dirtyTab != null) {
                        showUnsavedChangesDialog(dirtyTab, exitAfterSave = true)
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )
    }

    private fun setupListeners() {
        binding.btnNewTab.setOnClickListener { createNewTab(switchToNew = true) }

        binding.menuFile.setOnClickListener { showFileMenu(it) }
        binding.menuEdit.setOnClickListener { showEditMenu(it) }
        binding.menuView.setOnClickListener { showViewMenu(it) }

        binding.btnQuickUndo.setOnClickListener { performUndo() }
        binding.btnQuickRedo.setOnClickListener { performRedo() }
        binding.btnQuickSave.setOnClickListener { saveActiveTab() }

        // Status bar interactive shortcuts
        binding.statusLnCol.setOnClickListener { showGoToLineDialog() }
        binding.statusZoom.setOnClickListener { resetZoom() }
        binding.statusLineEnding.setOnClickListener { showLineEndingDialog() }
        binding.statusEncoding.setOnClickListener { showEncodingDialog() }
        binding.statusSync.setOnClickListener {
            if (!syncStore.isConfigured || isAuthExpired) {
                showCloudSyncDialog()
            } else {
                syncActiveTabNow()
            }
        }

        // Editor watchers
        binding.editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (!isProgrammaticEdit) {
                    previousEditorText = s?.toString() ?: ""
                }
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable?) {
                if (isProgrammaticEdit) return
                val newText = s?.toString() ?: ""
                val tab = activeTab()
                if (newText != previousEditorText) {
                    val wasDirty = tab.isDirty
                    val oldTitle = tab.title
                    tab.undoManager.recordChange(previousEditorText, newText)
                    tab.content = newText
                    tab.updatedAtMs = System.currentTimeMillis()
                    updateAutoTitleIfNeeded(tab)
                    previousEditorText = newText
                    if (tab.isDirty != wasDirty || tab.title != oldTitle) {
                        renderTabs()
                    }
                    updateUndoRedoButtons()
                    scheduleAutoSync()
                }
                updateStatusBar()
                if (binding.findReplaceBar.isVisible) {
                    refreshSearchMatches(keepCurrentIndex = true)
                }
            }
        })

        binding.editor.onSelectionChangedListener = { selStart, selEnd ->
            if (!isProgrammaticEdit && tabs.isNotEmpty()) {
                val tab = activeTab()
                tab.cursorStart = selStart.coerceAtLeast(0)
                tab.cursorEnd = selEnd.coerceAtLeast(0)
                updateStatusBar()
            }
        }

        // Keep native double-tap/long-press toolbar, augmented with Copy line & Copy all
        val copyActionsCallback = createEditorCopyActionModeCallback()
        binding.editor.customSelectionActionModeCallback = copyActionsCallback
        binding.editor.customInsertionActionModeCallback = copyActionsCallback

        // Find & Replace bar listeners
        binding.btnToggleReplace.setOnClickListener {
            setReplaceRowVisible(!isReplaceRowVisible)
        }
        binding.btnCloseFind.setOnClickListener { hideFindReplaceBar() }
        binding.btnMatchCase.setOnCheckedChangeListener { _, _ ->
            refreshSearchMatches(keepCurrentIndex = false)
        }
        binding.btnFindNext.setOnClickListener { findNext() }
        binding.btnFindPrev.setOnClickListener { findPrevious() }
        binding.btnReplaceOne.setOnClickListener { replaceCurrentMatch() }
        binding.btnReplaceAll.setOnClickListener { replaceAllMatches() }

        binding.etFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                refreshSearchMatches(keepCurrentIndex = false)
            }
        })
        binding.etFind.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                findNext()
                true
            } else {
                false
            }
        }
    }

    // region Keyboard Shortcuts (Hardware / Bluetooth / ChromeOS)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val ctrl = event.isCtrlPressed
            val shift = event.isShiftPressed
            when (event.keyCode) {
                KeyEvent.KEYCODE_F3 -> {
                    if (shift) findPrevious() else findNext()
                    return true
                }
                KeyEvent.KEYCODE_F5 -> {
                    insertTimeDate()
                    return true
                }
                KeyEvent.KEYCODE_ESCAPE -> {
                    if (binding.findReplaceBar.isVisible) {
                        hideFindReplaceBar()
                        return true
                    }
                }
                KeyEvent.KEYCODE_N -> if (ctrl) {
                    createNewTab(switchToNew = true)
                    return true
                }
                KeyEvent.KEYCODE_O -> if (ctrl) {
                    launchOpenDocument()
                    return true
                }
                KeyEvent.KEYCODE_S -> if (ctrl) {
                    if (shift) launchSaveAsDocument() else saveActiveTab()
                    return true
                }
                KeyEvent.KEYCODE_W -> if (ctrl) {
                    requestCloseTab(activeTabIndex)
                    return true
                }
                KeyEvent.KEYCODE_Z -> if (ctrl) {
                    if (shift) performRedo() else performUndo()
                    return true
                }
                KeyEvent.KEYCODE_Y -> if (ctrl) {
                    performRedo()
                    return true
                }
                KeyEvent.KEYCODE_F -> if (ctrl) {
                    showFindReplaceBar(showReplace = false)
                    return true
                }
                KeyEvent.KEYCODE_H -> if (ctrl) {
                    showFindReplaceBar(showReplace = true)
                    return true
                }
                KeyEvent.KEYCODE_G -> if (ctrl) {
                    showGoToLineDialog()
                    return true
                }
                KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS -> if (ctrl) {
                    adjustZoom(SettingsStore.ZOOM_STEP)
                    return true
                }
                KeyEvent.KEYCODE_MINUS -> if (ctrl) {
                    adjustZoom(-SettingsStore.ZOOM_STEP)
                    return true
                }
                KeyEvent.KEYCODE_0 -> if (ctrl) {
                    resetZoom()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // endregion

    // region Menus

    private fun showFileMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menuInflater.inflate(R.menu.menu_file, menu)
            menu.findItem(R.id.action_save)?.isEnabled = true
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_new_tab -> {
                        createNewTab(switchToNew = true)
                        true
                    }
                    R.id.action_open -> {
                        launchOpenDocument()
                        true
                    }
                    R.id.action_recent -> {
                        showRecentFilesDialog()
                        true
                    }
                    R.id.action_save -> {
                        saveActiveTab()
                        true
                    }
                    R.id.action_save_as -> {
                        launchSaveAsDocument()
                        true
                    }
                    R.id.action_rename_tab -> {
                        showRenameTabDialog(activeTab())
                        true
                    }
                    R.id.action_cloud_load -> {
                        showCloudNotesDialog()
                        true
                    }
                    R.id.action_cloud_sync -> {
                        showCloudSyncDialog()
                        true
                    }
                    R.id.action_share -> {
                        shareActiveTab()
                        true
                    }
                    R.id.action_close_tab -> {
                        requestCloseTab(activeTabIndex)
                        true
                    }
                    R.id.action_exit -> {
                        requestExitApp()
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showEditMenu(anchor: View) {
        val tab = activeTab()
        val hasSelection = binding.editor.selectionStart != binding.editor.selectionEnd
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clipDesc = clipboard.primaryClipDescription
        val hasClipboard = clipboard.hasPrimaryClip() &&
            (clipDesc == null ||
                clipDesc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                clipDesc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML))

        PopupMenu(this, anchor).apply {
            menuInflater.inflate(R.menu.menu_edit, menu)
            menu.findItem(R.id.action_undo)?.isEnabled = tab.undoManager.canUndo
            menu.findItem(R.id.action_redo)?.isEnabled = tab.undoManager.canRedo
            menu.findItem(R.id.action_cut)?.isEnabled = hasSelection
            menu.findItem(R.id.action_copy)?.isEnabled = hasSelection
            menu.findItem(R.id.action_copy_line)?.isEnabled = currentLineText().isNotEmpty()
            menu.findItem(R.id.action_copy_all)?.isEnabled = !binding.editor.text.isNullOrEmpty()
            menu.findItem(R.id.action_delete)?.isEnabled = hasSelection
            menu.findItem(R.id.action_paste)?.isEnabled = hasClipboard
            menu.findItem(R.id.action_find_next)?.isEnabled = binding.etFind.text.isNotEmpty()

            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_undo -> {
                        performUndo()
                        true
                    }
                    R.id.action_redo -> {
                        performRedo()
                        true
                    }
                    R.id.action_cut -> {
                        binding.editor.onTextContextMenuItem(android.R.id.cut)
                        true
                    }
                    R.id.action_copy -> {
                        binding.editor.onTextContextMenuItem(android.R.id.copy)
                        true
                    }
                    R.id.action_copy_line -> {
                        copyCurrentLine()
                        true
                    }
                    R.id.action_copy_all -> {
                        copyAllText()
                        true
                    }
                    R.id.action_paste -> {
                        binding.editor.onTextContextMenuItem(android.R.id.paste)
                        true
                    }
                    R.id.action_delete -> {
                        deleteSelection()
                        true
                    }
                    R.id.action_find -> {
                        showFindReplaceBar(showReplace = false)
                        true
                    }
                    R.id.action_find_next -> {
                        if (!binding.findReplaceBar.isVisible) {
                            showFindReplaceBar(showReplace = false)
                        } else {
                            findNext()
                        }
                        true
                    }
                    R.id.action_replace -> {
                        showFindReplaceBar(showReplace = true)
                        true
                    }
                    R.id.action_goto -> {
                        showGoToLineDialog()
                        true
                    }
                    R.id.action_select_all -> {
                        binding.editor.requestFocus()
                        binding.editor.selectAll()
                        true
                    }
                    R.id.action_time_date -> {
                        insertTimeDate()
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showViewMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menuInflater.inflate(R.menu.menu_view, menu)
            menu.findItem(R.id.action_word_wrap)?.isChecked = settings.wordWrap
            menu.findItem(R.id.action_status_bar)?.isChecked = settings.showStatusBar

            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_word_wrap -> {
                        settings.wordWrap = !settings.wordWrap
                        applyEditorAppearance()
                        true
                    }
                    R.id.action_status_bar -> {
                        settings.showStatusBar = !settings.showStatusBar
                        applyStatusBarVisibility()
                        true
                    }
                    R.id.action_zoom_in -> {
                        adjustZoom(SettingsStore.ZOOM_STEP)
                        true
                    }
                    R.id.action_zoom_out -> {
                        adjustZoom(-SettingsStore.ZOOM_STEP)
                        true
                    }
                    R.id.action_zoom_reset -> {
                        resetZoom()
                        true
                    }
                    R.id.action_font -> {
                        showFontDialog()
                        true
                    }
                    R.id.action_theme -> {
                        showThemeDialog()
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    // endregion

    // region Tabs Management

    private fun activeTab(): NotepadTab = tabs[activeTabIndex]

    private fun restoreSessionOrCreateInitialTab() {
        val session = sessionStore.load()
        if (session != null && session.tabs.isNotEmpty()) {
            tabs.clear()
            tabs.addAll(session.tabs)
            tabs.forEach { tab ->
                if (tab.uriString == null && !tab.hasCustomTitle && tab.content.isNotBlank()) {
                    updateAutoTitleIfNeeded(tab)
                }
            }
            activeTabIndex = session.activeIndex.coerceIn(0, tabs.lastIndex)
        } else {
            tabs.clear()
            tabs.add(NotepadTab())
            activeTabIndex = 0
        }
    }

    private fun createNewTab(
        title: String = NotepadTab.DEFAULT_TITLE,
        content: String = "",
        uriString: String? = null,
        encoding: TextEncoding = TextEncoding.UTF_8,
        lineEnding: LineEnding = LineEnding.CRLF,
        markAsDirty: Boolean = false,
        switchToNew: Boolean = true
    ): NotepadTab {
        syncActiveTabFromEditor()
        val tab = NotepadTab(
            title = title,
            uriString = uriString,
            content = content,
            savedContent = if (markAsDirty) "" else content,
            encoding = encoding,
            lineEnding = lineEnding
        )
        tabs.add(tab)
        if (switchToNew) {
            activeTabIndex = tabs.lastIndex
            bindActiveTabToEditor(restoreScroll = false)
        }
        renderTabs()
        updateUndoRedoButtons()
        if (switchToNew) {
            binding.tabScrollView.post {
                binding.tabScrollView.fullScroll(View.FOCUS_RIGHT)
            }
        }
        return tab
    }

    private fun switchToTab(index: Int) {
        if (index == activeTabIndex || index !in tabs.indices) return
        syncActiveTabFromEditor()
        activeTabIndex = index
        bindActiveTabToEditor(restoreScroll = true)
        renderTabs()
        updateUndoRedoButtons()
        if (binding.findReplaceBar.isVisible) {
            refreshSearchMatches(keepCurrentIndex = false)
        }
    }

    private fun requestCloseTab(index: Int) {
        if (index !in tabs.indices) return
        if (index == activeTabIndex) syncActiveTabFromEditor()
        val tab = tabs[index]
        if (tab.isDirty) {
            showUnsavedChangesDialog(tab, exitAfterSave = false)
        } else {
            closeTabImmediate(tab.id)
        }
    }

    private fun closeTabImmediate(tabId: String) {
        val index = tabs.indexOfFirst { it.id == tabId }
        if (index == -1) return

        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            tabs.add(NotepadTab())
            activeTabIndex = 0
        } else if (activeTabIndex >= tabs.size) {
            activeTabIndex = tabs.lastIndex
        } else if (index < activeTabIndex) {
            activeTabIndex--
        }

        bindActiveTabToEditor(restoreScroll = true)
        renderTabs()
        updateUndoRedoButtons()
        if (binding.findReplaceBar.isVisible) {
            refreshSearchMatches(keepCurrentIndex = false)
        }
    }

    private fun syncActiveTabFromEditor() {
        if (tabs.isEmpty()) return
        val tab = activeTab()
        tab.content = binding.editor.text?.toString() ?: ""
        tab.cursorStart = binding.editor.selectionStart.coerceIn(0, tab.content.length)
        tab.cursorEnd = binding.editor.selectionEnd.coerceIn(0, tab.content.length)
        tab.scrollX = binding.editorHorizontalScroll.scrollX
        tab.scrollY = binding.editorVerticalScroll.scrollY
    }

    private fun bindActiveTabToEditor(restoreScroll: Boolean) {
        val tab = activeTab()
        isProgrammaticEdit = true
        clearSearchHighlights()
        binding.editor.setText(tab.content)
        val safeStart = tab.cursorStart.coerceIn(0, tab.content.length)
        val safeEnd = tab.cursorEnd.coerceIn(0, tab.content.length)
        binding.editor.setSelection(safeStart, safeEnd)
        previousEditorText = tab.content
        isProgrammaticEdit = false

        if (restoreScroll) {
            binding.editorVerticalScroll.post {
                binding.editorVerticalScroll.scrollTo(0, tab.scrollY)
            }
            binding.editorHorizontalScroll.post {
                binding.editorHorizontalScroll.scrollTo(tab.scrollX, 0)
            }
        } else {
            binding.editorVerticalScroll.scrollTo(0, 0)
            binding.editorHorizontalScroll.scrollTo(0, 0)
        }
        updateStatusBar()
    }

    private fun renderTabs() {
        val container = binding.tabContainer
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)

        tabs.forEachIndexed { index, tab ->
            val tabView = inflater.inflate(R.layout.item_tab, container, false)
            val isActive = index == activeTabIndex
            tabView.setBackgroundResource(
                if (isActive) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive
            )

            val dirtyDot = tabView.findViewById<View>(R.id.tabDirtyDot)
            val titleView = tabView.findViewById<TextView>(R.id.tabTitle)
            val closeBtn = tabView.findViewById<ImageButton>(R.id.tabCloseButton)

            dirtyDot.isVisible = tab.isDirty
            titleView.text = tab.title
            titleView.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isActive) R.color.notepad_text_primary else R.color.notepad_text_secondary
                )
            )
            titleView.typeface = if (isActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

            tabView.setOnClickListener { switchToTab(index) }
            tabView.setOnLongClickListener {
                showRenameTabDialog(tab)
                true
            }
            closeBtn.setOnClickListener { requestCloseTab(index) }

            container.addView(tabView)
        }
    }

    // endregion

    // region Editing Actions

    private fun performUndo() {
        val tab = activeTab()
        val current = binding.editor.text?.toString() ?: ""
        val result = tab.undoManager.undo(current) ?: return
        applyUndoRedoResult(result.text, result.cursorPosition)
    }

    private fun performRedo() {
        val tab = activeTab()
        val current = binding.editor.text?.toString() ?: ""
        val result = tab.undoManager.redo(current) ?: return
        applyUndoRedoResult(result.text, result.cursorPosition)
    }

    private fun applyUndoRedoResult(newText: String, cursorPosition: Int) {
        isProgrammaticEdit = true
        clearSearchHighlights()
        binding.editor.setText(newText)
        val safeCursor = cursorPosition.coerceIn(0, newText.length)
        binding.editor.setSelection(safeCursor)
        val tab = activeTab()
        tab.content = newText
        tab.updatedAtMs = System.currentTimeMillis()
        updateAutoTitleIfNeeded(tab)
        tab.cursorStart = safeCursor
        tab.cursorEnd = safeCursor
        previousEditorText = newText
        isProgrammaticEdit = false

        renderTabs()
        updateUndoRedoButtons()
        updateStatusBar()
        scheduleAutoSync()
        if (binding.findReplaceBar.isVisible) {
            refreshSearchMatches(keepCurrentIndex = true)
        }
    }

    private fun updateUndoRedoButtons() {
        val tab = activeTab()
        binding.btnQuickUndo.isEnabled = tab.undoManager.canUndo
        binding.btnQuickUndo.alpha = if (tab.undoManager.canUndo) 1f else 0.35f
        binding.btnQuickRedo.isEnabled = tab.undoManager.canRedo
        binding.btnQuickRedo.alpha = if (tab.undoManager.canRedo) 1f else 0.35f
    }

    private fun deleteSelection() {
        val editable = binding.editor.text ?: return
        val start = binding.editor.selectionStart.coerceAtLeast(0)
        val end = binding.editor.selectionEnd.coerceAtLeast(0)
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        if (lo != hi) {
            editable.delete(lo, hi)
        }
    }

    private fun insertTimeDate() {
        val formatted = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()).format(Date())
        val editable = binding.editor.text ?: return
        val start = binding.editor.selectionStart.coerceAtLeast(0)
        val end = binding.editor.selectionEnd.coerceAtLeast(0)
        editable.replace(minOf(start, end), maxOf(start, end), formatted)
    }

    // endregion

    // region Find & Replace

    private fun showFindReplaceBar(showReplace: Boolean) {
        binding.findReplaceBar.isVisible = true
        setReplaceRowVisible(showReplace)

        // Pre-fill selected text if short and single-line
        val selStart = binding.editor.selectionStart
        val selEnd = binding.editor.selectionEnd
        if (selStart >= 0 && selEnd > selStart && binding.etFind.text.isEmpty()) {
            val selected = binding.editor.text?.substring(selStart, selEnd).orEmpty()
            if (selected.isNotEmpty() && selected.length <= 80 && !selected.contains('\n')) {
                binding.etFind.setText(selected)
                binding.etFind.setSelection(selected.length)
            }
        }

        binding.etFind.requestFocus()
        showKeyboard(binding.etFind)
        refreshSearchMatches(keepCurrentIndex = false)
    }

    private fun setReplaceRowVisible(visible: Boolean) {
        isReplaceRowVisible = visible
        binding.replaceRow.isVisible = visible
        binding.btnToggleReplace.setImageResource(
            if (visible) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down
        )
    }

    private fun hideFindReplaceBar() {
        binding.findReplaceBar.isVisible = false
        clearSearchHighlights()
        searchMatches = emptyList()
        currentMatchIndex = -1
        binding.tvMatchCount.text = ""
        binding.editor.requestFocus()
    }

    private fun refreshSearchMatches(keepCurrentIndex: Boolean) {
        val query = binding.etFind.text?.toString().orEmpty()
        val text = binding.editor.text?.toString().orEmpty()
        if (query.isEmpty()) {
            searchMatches = emptyList()
            currentMatchIndex = -1
            binding.tvMatchCount.text = ""
            clearSearchHighlights()
            return
        }

        searchMatches = SearchEngine.findAll(
            text = text,
            query = query,
            matchCase = binding.btnMatchCase.isChecked
        )
        if (searchMatches.isEmpty()) {
            currentMatchIndex = -1
            binding.tvMatchCount.text = getString(R.string.no_results)
            clearSearchHighlights()
            return
        }

        currentMatchIndex = if (keepCurrentIndex && currentMatchIndex in searchMatches.indices) {
            currentMatchIndex
        } else {
            val cursor = binding.editor.selectionStart.coerceAtLeast(0)
            SearchEngine.findNextIndex(searchMatches, cursor, wrapAround = true)
        }
        updateMatchCountLabel()
        applySearchHighlights()
    }

    private fun findNext() {
        if (!binding.findReplaceBar.isVisible) {
            showFindReplaceBar(showReplace = false)
            return
        }
        val query = binding.etFind.text?.toString().orEmpty()
        if (query.isEmpty()) return

        if (searchMatches.isEmpty()) {
            refreshSearchMatches(keepCurrentIndex = false)
            if (searchMatches.isEmpty()) return
        } else {
            currentMatchIndex = (currentMatchIndex + 1) % searchMatches.size
        }
        selectCurrentMatch()
    }

    private fun findPrevious() {
        val query = binding.etFind.text?.toString().orEmpty()
        if (query.isEmpty()) return

        if (searchMatches.isEmpty()) {
            refreshSearchMatches(keepCurrentIndex = false)
            if (searchMatches.isEmpty()) return
        } else {
            currentMatchIndex = if (currentMatchIndex <= 0) {
                searchMatches.lastIndex
            } else {
                currentMatchIndex - 1
            }
        }
        selectCurrentMatch()
    }

    private fun selectCurrentMatch() {
        val match = searchMatches.getOrNull(currentMatchIndex) ?: return
        val len = binding.editor.text?.length ?: 0
        val start = match.start.coerceIn(0, len)
        val end = match.end.coerceIn(start, len)
        binding.editor.setSelection(start, end)
        scrollEditorToOffset(start)
        updateMatchCountLabel()
        applySearchHighlights()
    }

    private fun replaceCurrentMatch() {
        val query = binding.etFind.text?.toString().orEmpty()
        if (query.isEmpty()) return
        if (searchMatches.isEmpty() || currentMatchIndex !in searchMatches.indices) {
            refreshSearchMatches(keepCurrentIndex = false)
            if (searchMatches.isEmpty()) return
        }
        val match = searchMatches[currentMatchIndex]
        val replacement = binding.etReplace.text?.toString().orEmpty()
        val editable = binding.editor.text ?: return
        if (match.end <= editable.length) {
            editable.replace(match.start, match.end, replacement)
            refreshSearchMatches(keepCurrentIndex = false)
            if (searchMatches.isNotEmpty()) {
                selectCurrentMatch()
            }
        }
    }

    private fun replaceAllMatches() {
        val query = binding.etFind.text?.toString().orEmpty()
        if (query.isEmpty()) return
        val replacement = binding.etReplace.text?.toString().orEmpty()
        val currentText = binding.editor.text?.toString().orEmpty()
        val result = SearchEngine.replaceAll(
            text = currentText,
            query = query,
            replacement = replacement,
            matchCase = binding.btnMatchCase.isChecked
        )
        if (result.count == 0) {
            Toast.makeText(this, R.string.no_results, Toast.LENGTH_SHORT).show()
            return
        }

        val tab = activeTab()
        tab.undoManager.recordChange(currentText, result.text)
        isProgrammaticEdit = true
        clearSearchHighlights()
        binding.editor.setText(result.text)
        binding.editor.setSelection(0)
        tab.content = result.text
        tab.updatedAtMs = System.currentTimeMillis()
        updateAutoTitleIfNeeded(tab)
        previousEditorText = result.text
        isProgrammaticEdit = false

        renderTabs()
        updateUndoRedoButtons()
        updateStatusBar()
        scheduleAutoSync()
        refreshSearchMatches(keepCurrentIndex = false)
        Toast.makeText(this, getString(R.string.replaced_count, result.count), Toast.LENGTH_SHORT).show()
    }

    private fun updateMatchCountLabel() {
        binding.tvMatchCount.text = if (searchMatches.isEmpty()) {
            getString(R.string.no_results)
        } else {
            "${currentMatchIndex + 1}/${searchMatches.size}"
        }
    }

    private fun applySearchHighlights() {
        val editable = binding.editor.text ?: return
        clearSearchHighlights()
        val baseColor = ContextCompat.getColor(this, R.color.notepad_match_bg)
        val activeColor = ContextCompat.getColor(this, R.color.notepad_match_active_bg)

        searchMatches.forEachIndexed { idx, match ->
            if (match.start in 0..editable.length && match.end in match.start..editable.length) {
                editable.setSpan(
                    SearchHighlightSpan(if (idx == currentMatchIndex) activeColor else baseColor),
                    match.start,
                    match.end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
    }

    private fun clearSearchHighlights() {
        val editable = binding.editor.text ?: return
        val spans = editable.getSpans(0, editable.length, SearchHighlightSpan::class.java)
        for (span in spans) {
            editable.removeSpan(span)
        }
    }

    private fun scrollEditorToOffset(offset: Int) {
        val layout = binding.editor.layout ?: return
        val line = layout.getLineForOffset(offset.coerceIn(0, binding.editor.text?.length ?: 0))
        val targetY = (layout.getLineTop(line) - binding.editorVerticalScroll.height / 3).coerceAtLeast(0)
        binding.editorVerticalScroll.smoothScrollTo(0, targetY)
    }

    // endregion

    // region Appearance, Zoom & Status Bar

    private fun applyEditorAppearance() {
        val scaledSize = settings.baseFontSizeSp * (settings.zoomPercent / 100f)
        binding.editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSize)

        val baseTypeface = when (settings.fontFamily) {
            EditorFontFamily.MONOSPACE -> Typeface.MONOSPACE
            EditorFontFamily.SANS_SERIF -> Typeface.SANS_SERIF
            EditorFontFamily.SERIF -> Typeface.SERIF
        }
        val style = when {
            settings.fontBold && settings.fontItalic -> Typeface.BOLD_ITALIC
            settings.fontBold -> Typeface.BOLD
            settings.fontItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        binding.editor.typeface = Typeface.create(baseTypeface, style)

        val wrap = settings.wordWrap
        binding.editor.setHorizontallyScrolling(!wrap)
        binding.editorHorizontalScroll.isFillViewport = true

        val verticalParams = binding.editorVerticalScroll.layoutParams
        val editorParams = binding.editor.layoutParams
        if (wrap) {
            verticalParams.width = ViewGroup.LayoutParams.MATCH_PARENT
            editorParams.width = ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            verticalParams.width = ViewGroup.LayoutParams.WRAP_CONTENT
            editorParams.width = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        binding.editorVerticalScroll.layoutParams = verticalParams
        binding.editor.layoutParams = editorParams
        binding.editor.requestLayout()

        updateStatusBar()
    }

    private fun applyStatusBarVisibility() {
        val visible = settings.showStatusBar
        binding.statusBarDivider.isVisible = visible
        binding.statusBarScroll.isVisible = visible
    }

    private fun adjustZoom(delta: Int) {
        settings.zoomPercent = (settings.zoomPercent + delta)
            .coerceIn(SettingsStore.MIN_ZOOM, SettingsStore.MAX_ZOOM)
        applyEditorAppearance()
    }

    private fun resetZoom() {
        settings.zoomPercent = 100
        applyEditorAppearance()
    }

    private fun updateStatusBar() {
        if (tabs.isEmpty()) return
        val tab = activeTab()
        val text = binding.editor.text ?: ""
        val cursor = binding.editor.selectionStart.coerceIn(0, text.length)
        val pos = TextMetrics.getCursorPosition(text, cursor)

        binding.statusLnCol.text = getString(R.string.status_ln_col, pos.line, pos.column)
        binding.statusChars.text = getString(R.string.status_chars, text.length)
        binding.statusZoom.text = getString(R.string.status_zoom, settings.zoomPercent)
        binding.statusLineEnding.text = tab.lineEnding.label
        binding.statusEncoding.text = tab.encoding.label
        binding.statusSync.text = syncStatusLabel.ifBlank {
            getString(if (syncStore.isConfigured) R.string.cloud_synced else R.string.cloud_local)
        }
    }

    private fun applyThemeMode(mode: AppThemeMode) {
        val nightMode = when (mode) {
            AppThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            AppThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AppThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    // endregion

    // region File Operations (SAF)

    private fun launchOpenDocument() {
        openDocumentLauncher.launch(arrayOf("text/*", "*/*"))
    }

    private fun launchSaveAsDocument() {
        val tab = activeTab()
        val suggestedName = if (tab.title == NotepadTab.DEFAULT_TITLE) {
            "Untitled.txt"
        } else if (tab.title.contains('.')) {
            tab.title
        } else {
            "${tab.title}.txt"
        }
        createDocumentLauncher.launch(suggestedName)
    }

    private fun saveActiveTab() {
        syncActiveTabFromEditor()
        val tab = activeTab()
        val existingUri = tab.uriString
        if (existingUri != null) {
            saveActiveTabToUri(Uri.parse(existingUri), isSaveAs = false)
        } else {
            launchSaveAsDocument()
        }
    }

    private fun saveActiveTabToUri(uri: Uri, isSaveAs: Boolean) {
        val tab = activeTab()
        syncActiveTabFromEditor()
        runCatching {
            val charset = Charset.forName(tab.encoding.charsetName)
            val outputText = TextMetrics.applyLineEnding(tab.content, tab.lineEnding)
            contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                stream.write(outputText.toByteArray(charset))
                stream.flush()
            } ?: error("Output stream unavailable")

            val fileName = resolveDisplayName(uri) ?: tab.title
            tab.hasCustomTitle = true
            tab.markSaved(newTitle = fileName, newUri = uri.toString())
            settings.addRecentFile(fileName, uri.toString())
            renderTabs()
            Toast.makeText(this, getString(R.string.saved_toast, fileName), Toast.LENGTH_SHORT).show()

            val pending = pendingAfterSave
            pendingAfterSave = PendingAfterSave.None
            when (pending) {
                is PendingAfterSave.CloseTab -> closeTabImmediate(pending.tabId)
                PendingAfterSave.ExitApp -> requestExitApp()
                PendingAfterSave.None -> Unit
            }
        }.onFailure { err ->
            pendingAfterSave = PendingAfterSave.None
            if (isSaveAs) {
                Toast.makeText(
                    this,
                    getString(R.string.cannot_save_file, err.localizedMessage ?: "error"),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                // Existing URI lost write permission or vanished: fall back to Save As
                launchSaveAsDocument()
            }
        }
    }

    private fun openUri(uri: Uri) {
        // Focus tab if already open
        val existingIdx = tabs.indexOfFirst { it.uriString == uri.toString() }
        if (existingIdx != -1) {
            switchToTab(existingIdx)
            return
        }

        runCatching {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Input stream unavailable")

            val encoding = detectEncoding(bytes)
            val rawText = String(bytes, Charset.forName(encoding.charsetName))
                .removePrefix("\uFEFF")
            val lineEnding = TextMetrics.detectLineEnding(rawText)
            val normalizedText = TextMetrics.normalizeToLf(rawText)
            val name = resolveDisplayName(uri) ?: "document.txt"

            // Reuse single empty untitled tab if untouched
            val reuseCurrent = tabs.size == 1 &&
                activeTab().uriString == null &&
                activeTab().content.isEmpty() &&
                !activeTab().isDirty

            if (reuseCurrent) {
                val tab = activeTab()
                tab.title = name
                tab.uriString = uri.toString()
                tab.content = normalizedText
                tab.savedContent = normalizedText
                tab.cursorStart = 0
                tab.cursorEnd = 0
                tab.scrollX = 0
                tab.scrollY = 0
                tab.encoding = encoding
                tab.lineEnding = lineEnding
                tab.undoManager.clear()
                bindActiveTabToEditor(restoreScroll = false)
                renderTabs()
                updateUndoRedoButtons()
            } else {
                createNewTab(
                    title = name,
                    content = normalizedText,
                    uriString = uri.toString(),
                    encoding = encoding,
                    lineEnding = lineEnding,
                    markAsDirty = false,
                    switchToNew = true
                )
            }
            settings.addRecentFile(name, uri.toString())
        }.onFailure { err ->
            Toast.makeText(
                this,
                getString(R.string.cannot_open_file, err.localizedMessage ?: "error"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun detectEncoding(bytes: ByteArray): TextEncoding {
        return when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                TextEncoding.UTF_16_LE
            else -> TextEncoding.UTF_8
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun takePersistablePermission(uri: Uri, writeAccess: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            if (writeAccess) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
        runCatching {
            contentResolver.takePersistableUriPermission(uri, flags)
        }
    }

    private fun shareActiveTab() {
        syncActiveTabFromEditor()
        val tab = activeTab()
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, tab.title)
            putExtra(Intent.EXTRA_TEXT, tab.content)
        }
        startActivity(Intent.createChooser(sendIntent, getString(R.string.action_share)))
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                val uri = intent.data ?: return
                openUri(uri)
            }
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                    ?.takeIf { it.isNotBlank() }
                    ?: NotepadTab.DEFAULT_TITLE
                createNewTab(
                    title = subject,
                    content = TextMetrics.normalizeToLf(sharedText),
                    markAsDirty = true,
                    switchToNew = true
                )
            }
        }
    }

    private fun requestExitApp() {
        syncActiveTabFromEditor()
        val dirtyTab = tabs.firstOrNull { it.isDirty }
        if (dirtyTab != null) {
            showUnsavedChangesDialog(dirtyTab, exitAfterSave = true)
        } else {
            finish()
        }
    }

    // endregion

    // region Dialogs

    private fun showUnsavedChangesDialog(tab: NotepadTab, exitAfterSave: Boolean) {
        val index = tabs.indexOfFirst { it.id == tab.id }
        if (index != -1 && index != activeTabIndex) {
            switchToTab(index)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.save_changes_title)
            .setMessage(getString(R.string.save_changes_message, tab.title))
            .setPositiveButton(R.string.btn_save) { _, _ ->
                pendingAfterSave = if (exitAfterSave) {
                    PendingAfterSave.ExitApp
                } else {
                    PendingAfterSave.CloseTab(tab.id)
                }
                saveActiveTab()
            }
            .setNegativeButton(R.string.btn_dont_save) { _, _ ->
                if (exitAfterSave) {
                    closeTabImmediate(tab.id)
                    val nextDirty = tabs.firstOrNull { it.isDirty }
                    if (nextDirty != null) {
                        showUnsavedChangesDialog(nextDirty, exitAfterSave = true)
                    } else {
                        finish()
                    }
                } else {
                    closeTabImmediate(tab.id)
                }
            }
            .setNeutralButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showGoToLineDialog() {
        val text = binding.editor.text ?: ""
        val totalLines = TextMetrics.getLineCount(text)
        val dialogBinding = DialogGotoLineBinding.inflate(layoutInflater)
        dialogBinding.etLineNumber.hint = getString(R.string.goto_hint, totalLines)

        val currentLine = TextMetrics.getCursorPosition(text, binding.editor.selectionStart).line
        dialogBinding.etLineNumber.setText(currentLine.toString())
        dialogBinding.etLineNumber.selectAll()

        AlertDialog.Builder(this)
            .setTitle(R.string.goto_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.btn_ok) { _, _ ->
                val targetLine = dialogBinding.etLineNumber.text?.toString()?.toIntOrNull()
                val offset = targetLine?.let { TextMetrics.getOffsetForLine(text, it) }
                if (offset != null) {
                    binding.editor.requestFocus()
                    binding.editor.setSelection(offset)
                    scrollEditorToOffset(offset)
                    updateStatusBar()
                } else {
                    Toast.makeText(
                        this,
                        getString(R.string.goto_invalid, totalLines),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showFontDialog() {
        val dialogBinding = DialogFontBinding.inflate(layoutInflater)
        val families = EditorFontFamily.entries
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            families.map { it.displayName }
        )
        dialogBinding.spinnerFontFamily.adapter = adapter
        dialogBinding.spinnerFontFamily.setSelection(families.indexOf(settings.fontFamily).coerceAtLeast(0))

        val minSize = 10
        var selectedSize = settings.baseFontSizeSp.toInt().coerceIn(minSize, 40)
        dialogBinding.seekFontSize.progress = selectedSize - minSize
        dialogBinding.cbBold.isChecked = settings.fontBold
        dialogBinding.cbItalic.isChecked = settings.fontItalic

        fun updatePreview() {
            val fam = families[dialogBinding.spinnerFontFamily.selectedItemPosition.coerceIn(families.indices)]
            val tf = when (fam) {
                EditorFontFamily.MONOSPACE -> Typeface.MONOSPACE
                EditorFontFamily.SANS_SERIF -> Typeface.SANS_SERIF
                EditorFontFamily.SERIF -> Typeface.SERIF
            }
            val style = when {
                dialogBinding.cbBold.isChecked && dialogBinding.cbItalic.isChecked -> Typeface.BOLD_ITALIC
                dialogBinding.cbBold.isChecked -> Typeface.BOLD
                dialogBinding.cbItalic.isChecked -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            dialogBinding.tvFontSizeLabel.text = "Size: $selectedSize sp"
            dialogBinding.tvFontPreview.typeface = Typeface.create(tf, style)
            dialogBinding.tvFontPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, selectedSize.toFloat())
        }

        dialogBinding.spinnerFontFamily.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) =
                    updatePreview()
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        dialogBinding.seekFontSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedSize = minSize + progress
                updatePreview()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        dialogBinding.cbBold.setOnCheckedChangeListener { _, _ -> updatePreview() }
        dialogBinding.cbItalic.setOnCheckedChangeListener { _, _ -> updatePreview() }
        updatePreview()

        AlertDialog.Builder(this)
            .setTitle(R.string.font_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.btn_apply) { _, _ ->
                settings.fontFamily = families[dialogBinding.spinnerFontFamily.selectedItemPosition]
                settings.baseFontSizeSp = selectedSize.toFloat()
                settings.fontBold = dialogBinding.cbBold.isChecked
                settings.fontItalic = dialogBinding.cbItalic.isChecked
                applyEditorAppearance()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showThemeDialog() {
        val modes = AppThemeMode.entries
        val checkedIndex = modes.indexOf(settings.themeMode).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.theme_title)
            .setSingleChoiceItems(modes.map { it.displayName }.toTypedArray(), checkedIndex) { dialog, which ->
                val chosen = modes[which]
                if (chosen != settings.themeMode) {
                    syncActiveTabFromEditor()
                    sessionStore.save(tabs, activeTabIndex)
                    settings.themeMode = chosen
                    applyThemeMode(chosen)
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showEncodingDialog() {
        val encodings = TextEncoding.entries
        val tab = activeTab()
        val checked = encodings.indexOf(tab.encoding).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.encoding_title)
            .setSingleChoiceItems(encodings.map { it.label }.toTypedArray(), checked) { dialog, which ->
                tab.encoding = encodings[which]
                updateStatusBar()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showLineEndingDialog() {
        val options = LineEnding.entries
        val tab = activeTab()
        val checked = options.indexOf(tab.lineEnding).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.line_ending_title)
            .setSingleChoiceItems(options.map { it.label }.toTypedArray(), checked) { dialog, which ->
                tab.lineEnding = options[which]
                updateStatusBar()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showRecentFilesDialog() {
        val recents = settings.getRecentFiles()
        if (recents.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.action_recent)
                .setMessage(R.string.recent_empty)
                .setPositiveButton(R.string.btn_ok, null)
                .show()
            return
        }
        val names = recents.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.action_recent)
            .setItems(names) { _, which ->
                openUri(Uri.parse(recents[which].uriString))
            }
            .setNeutralButton(R.string.btn_clear) { _, _ ->
                settings.clearRecentFiles()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun updateAutoTitleIfNeeded(tab: NotepadTab): Boolean {
        if (tab.uriString != null || tab.hasCustomTitle) return false
        val derived = TextMetrics.deriveTitleFromFirstLine(
            text = tab.content,
            maxLength = TextMetrics.DEFAULT_AUTO_TITLE_MAX_LENGTH,
            fallback = NotepadTab.DEFAULT_TITLE
        )
        return if (tab.title != derived) {
            tab.title = derived
            true
        } else {
            false
        }
    }

    private fun showRenameTabDialog(tab: NotepadTab) {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.rename_tab_hint)
            setSingleLine(true)
            setText(tab.title)
            selectAll()
            setBackgroundResource(R.drawable.bg_find_input)
            val padH = (12 * resources.displayMetrics.density).toInt()
            val padV = (10 * resources.displayMetrics.density).toInt()
            setPadding(padH, padV, padH, padV)
        }
        val wrapper = android.widget.FrameLayout(this).apply {
            val padH = (20 * resources.displayMetrics.density).toInt()
            val padTop = (12 * resources.displayMetrics.density).toInt()
            setPadding(padH, padTop, padH, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.rename_tab_title)
            .setView(wrapper)
            .setPositiveButton(R.string.btn_ok) { _, _ ->
                val newTitle = input.text?.toString()?.trim().orEmpty()
                if (newTitle.isNotEmpty()) {
                    tab.title = newTitle.take(64)
                    tab.hasCustomTitle = true
                    tab.updatedAtMs = System.currentTimeMillis()
                    renderTabs()
                    scheduleAutoSync()
                }
            }
            .setNeutralButton(R.string.rename_tab_auto) { _, _ ->
                tab.hasCustomTitle = false
                tab.title = TextMetrics.deriveTitleFromFirstLine(
                    text = tab.content,
                    maxLength = TextMetrics.DEFAULT_AUTO_TITLE_MAX_LENGTH,
                    fallback = NotepadTab.DEFAULT_TITLE
                )
                tab.updatedAtMs = System.currentTimeMillis()
                renderTabs()
                scheduleAutoSync()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun createEditorCopyActionModeCallback(): ActionMode.Callback {
        return object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                addCustomCopyItems(menu)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                addCustomCopyItems(menu)
                menu.findItem(R.id.action_copy_line)?.isEnabled = currentLineText().isNotEmpty()
                menu.findItem(R.id.action_copy_all)?.isEnabled = !binding.editor.text.isNullOrEmpty()
                return true
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                return when (item.itemId) {
                    R.id.action_copy_line -> {
                        copyCurrentLine()
                        mode.finish()
                        true
                    }
                    R.id.action_copy_all -> {
                        copyAllText()
                        mode.finish()
                        true
                    }
                    else -> false
                }
            }

            override fun onDestroyActionMode(mode: ActionMode) = Unit

            private fun addCustomCopyItems(menu: Menu) {
                if (menu.findItem(R.id.action_copy_line) == null) {
                    menu.add(Menu.NONE, R.id.action_copy_line, Menu.NONE, R.string.popup_copy_line)
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                }
                if (menu.findItem(R.id.action_copy_all) == null) {
                    menu.add(Menu.NONE, R.id.action_copy_all, Menu.NONE, R.string.popup_copy_all)
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                }
            }
        }
    }

    private fun currentLineText(): String {
        val text = binding.editor.text?.toString().orEmpty()
        if (text.isEmpty()) return ""
        val cursor = binding.editor.selectionStart.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let {
            if (it == -1 || cursor == 0) 0 else it + 1
        }
        val lineEnd = text.indexOf('\n', cursor).let { if (it == -1) text.length else it }
        return text.substring(lineStart, lineEnd)
    }

    private fun copyCurrentLine() {
        val line = currentLineText()
        if (line.isNotEmpty()) {
            copyToClipboard(line)
        }
    }

    private fun copyAllText() {
        val text = binding.editor.text?.toString().orEmpty()
        if (text.isNotEmpty()) {
            copyToClipboard(text)
        }
    }

    private fun copyToClipboard(value: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), value))
        Toast.makeText(this, R.string.copied_toast, Toast.LENGTH_SHORT).show()
    }

    private fun showKeyboard(view: View) {
        view.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // endregion

    // region Cloudflare Sync

    private fun setSyncStatus(label: String) {
        syncStatusLabel = label
        binding.statusSync.text = label
    }

    private fun scheduleAutoSync() {
        mainHandler.removeCallbacks(autoSyncRunnable)
        if (isAuthExpired) return
        val creds = syncStore.getCredentials() ?: return
        if (!creds.autoSync) return
        mainHandler.postDelayed(autoSyncRunnable, AUTO_SYNC_DEBOUNCE_MS)
    }

    private fun handleAuthFailure(promptUser: Boolean) {
        isAuthExpired = true
        mainHandler.removeCallbacks(autoSyncRunnable)
        setSyncStatus(getString(R.string.cloud_auth_error))
        if (promptUser && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !isCloudSyncDialogShowing) {
            hasPromptedAuthThisSession = true
            showCloudSyncDialog()
        }
    }

    private fun syncActiveTabNow() {
        if (!syncStore.isConfigured) {
            Toast.makeText(this, R.string.cloud_not_configured, Toast.LENGTH_SHORT).show()
            showCloudSyncDialog()
            return
        }
        if (isAuthExpired) {
            showCloudSyncDialog()
            return
        }
        syncActiveTabFromEditor()
        val tab = activeTab()
        pushTabToCloud(tab, force = false, silent = false)
    }

    private fun pushTabToCloud(tab: NotepadTab, force: Boolean, silent: Boolean) {
        val creds = syncStore.getCredentials() ?: return
        val noteId = tab.cloudId ?: tab.id
        val titleSnapshot = tab.title
        val contentSnapshot = tab.content
        val encodingSnapshot = tab.encoding
        val lineEndingSnapshot = tab.lineEnding
        val updatedAtSnapshot = if (tab.updatedAtMs > 0L) tab.updatedAtMs else System.currentTimeMillis()
        val lastSyncedSnapshot = tab.lastSyncedAtMs

        setSyncStatus(getString(R.string.cloud_syncing))

        syncExecutor.execute {
            val result = CloudSyncClient.putNote(
                rawBaseUrl = creds.workerUrl,
                syncKey = creds.syncKey,
                noteId = noteId,
                title = titleSnapshot,
                content = contentSnapshot,
                encoding = encodingSnapshot,
                lineEnding = lineEndingSnapshot,
                updatedAt = updatedAtSnapshot,
                lastSyncedAt = lastSyncedSnapshot,
                force = force
            )
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                when (result) {
                    is SyncResult.Success -> {
                        tab.cloudId = noteId
                        tab.lastSyncedAtMs = result.data
                        if (tab.updatedAtMs < result.data) {
                            tab.updatedAtMs = result.data
                        }
                        sessionStore.save(tabs, activeTabIndex)
                        setSyncStatus(getString(R.string.cloud_synced))
                        if (!silent) {
                            Toast.makeText(
                                this,
                                getString(R.string.cloud_saved_toast, tab.title),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    is SyncResult.Conflict -> {
                        setSyncStatus(getString(R.string.cloud_offline))
                        showCloudConflictDialog(tab, result.remote)
                    }
                    is SyncResult.Error -> {
                        if (result.code == 401) {
                            handleAuthFailure(promptUser = !silent || !hasPromptedAuthThisSession)
                        } else {
                            setSyncStatus(getString(R.string.cloud_offline))
                            if (!silent) {
                                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun showCloudConflictDialog(tab: NotepadTab, remote: CloudNoteDetail) {
        AlertDialog.Builder(this)
            .setTitle(R.string.cloud_conflict_title)
            .setMessage(getString(R.string.cloud_conflict_msg, tab.title))
            .setPositiveButton(R.string.cloud_use_remote) { _, _ ->
                applyRemoteNoteToTab(tab, remote)
            }
            .setNegativeButton(R.string.cloud_keep_local) { _, _ ->
                pushTabToCloud(tab, force = true, silent = false)
            }
            .setNeutralButton(R.string.cloud_keep_both) { _, _ ->
                val copyTitle = "${remote.title} (cloud)"
                createNewTab(
                    title = copyTitle,
                    content = TextMetrics.normalizeToLf(remote.content),
                    encoding = remote.encoding,
                    lineEnding = remote.lineEnding,
                    markAsDirty = false,
                    switchToNew = true
                ).apply {
                    updatedAtMs = remote.updatedAt
                    lastSyncedAtMs = 0L
                }
            }
            .show()
    }

    private fun pullActiveTabOnResume() {
        if (isAuthExpired) return
        val creds = syncStore.getCredentials() ?: return
        if (!creds.autoSync || tabs.isEmpty() || isAutoPullInFlight) return
        syncActiveTabFromEditor()
        val tab = activeTab()
        val cloudIdSnapshot = tab.cloudId ?: return
        if (tab.isCloudDirty) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastAutoPullElapsedMs < AUTO_PULL_MIN_INTERVAL_MS) return

        val tabIdSnapshot = tab.id
        val contentSnapshot = tab.content
        val titleSnapshot = tab.title
        val syncedSnapshot = tab.lastSyncedAtMs
        isAutoPullInFlight = true
        lastAutoPullElapsedMs = now

        syncExecutor.execute {
            val result = CloudSyncClient.getNote(creds.workerUrl, creds.syncKey, cloudIdSnapshot)
            mainHandler.post {
                isAutoPullInFlight = false
                if (isFinishing || isDestroyed) return@post
                val idx = tabs.indexOfFirst { it.id == tabIdSnapshot }
                if (idx == -1) return@post
                val currentTab = tabs[idx]
                val currentContent = if (idx == activeTabIndex) {
                    TextMetrics.normalizeToLf(binding.editor.text?.toString().orEmpty())
                } else {
                    currentTab.content
                }
                if (currentTab.cloudId != cloudIdSnapshot ||
                    currentTab.isCloudDirty ||
                    currentTab.lastSyncedAtMs != syncedSnapshot ||
                    currentContent != contentSnapshot ||
                    currentTab.title != titleSnapshot
                ) {
                    return@post
                }
                when (result) {
                    is SyncResult.Success -> {
                        val remote = result.data
                        val remoteContent = TextMetrics.normalizeToLf(remote.content)
                        val changed = remoteContent != currentTab.content ||
                            remote.title != currentTab.title ||
                            remote.encoding != currentTab.encoding ||
                            remote.lineEnding != currentTab.lineEnding
                        if (remote.updatedAt > syncedSnapshot && changed) {
                            applyRemoteNoteToTab(currentTab, remote, silent = true)
                            sessionStore.save(tabs, activeTabIndex)
                        } else if (remote.updatedAt > currentTab.lastSyncedAtMs) {
                            currentTab.lastSyncedAtMs = remote.updatedAt
                            if (currentTab.updatedAtMs < remote.updatedAt) {
                                currentTab.updatedAtMs = remote.updatedAt
                            }
                            sessionStore.save(tabs, activeTabIndex)
                            setSyncStatus(getString(R.string.cloud_synced))
                        }
                    }
                    is SyncResult.Error -> {
                        if (result.code == 401) {
                            handleAuthFailure(promptUser = !hasPromptedAuthThisSession)
                        } else if (result.code != 404) {
                            setSyncStatus(getString(R.string.cloud_offline))
                        }
                    }
                    is SyncResult.Conflict -> Unit
                }
            }
        }
    }

    private fun applyRemoteNoteToTab(
        tab: NotepadTab,
        remote: CloudNoteDetail,
        silent: Boolean = false
    ) {
        val normalized = TextMetrics.normalizeToLf(remote.content)
        tab.title = remote.title
        tab.content = normalized
        tab.savedContent = normalized
        tab.encoding = remote.encoding
        tab.lineEnding = remote.lineEnding
        tab.cloudId = remote.id
        tab.updatedAtMs = remote.updatedAt
        tab.lastSyncedAtMs = remote.updatedAt
        tab.hasCustomTitle = remote.title != NotepadTab.DEFAULT_TITLE &&
            remote.title != TextMetrics.deriveTitleFromFirstLine(normalized)
        tab.undoManager.clear()
        val idx = tabs.indexOfFirst { it.id == tab.id }
        if (idx == activeTabIndex) {
            bindActiveTabToEditor(restoreScroll = false)
        }
        renderTabs()
        updateUndoRedoButtons()
        setSyncStatus(getString(R.string.cloud_synced))
        if (!silent) {
            Toast.makeText(this, getString(R.string.cloud_loaded_toast, remote.title), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showCloudSyncDialog() {
        if (isCloudSyncDialogShowing || isFinishing || isDestroyed) return
        val dialogBinding = DialogCloudSyncBinding.inflate(layoutInflater)
        val existing = syncStore.getCredentials()
        if (existing != null) {
            dialogBinding.etWorkerUrl.setText(existing.workerUrl)
            dialogBinding.etSyncKey.setText(existing.syncKey)
            dialogBinding.cbAutoSync.isChecked = existing.autoSync
            dialogBinding.tvSyncStatusMessage.isVisible = true
            dialogBinding.tvSyncStatusMessage.text = getString(
                if (isAuthExpired) R.string.cloud_auth_expired_msg else R.string.cloud_connected
            )
            if (isAuthExpired) {
                dialogBinding.etSyncKey.requestFocus()
                dialogBinding.etSyncKey.selectAll()
            }
        } else {
            dialogBinding.cbAutoSync.isChecked = true
        }

        var keyVisible = false
        dialogBinding.btnToggleKeyVisibility.setOnClickListener {
            keyVisible = !keyVisible
            val cursor = dialogBinding.etSyncKey.selectionEnd.coerceAtLeast(0)
            dialogBinding.etSyncKey.inputType = if (keyVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            dialogBinding.etSyncKey.setSelection(cursor)
            dialogBinding.btnToggleKeyVisibility.text = getString(
                if (keyVisible) R.string.cloud_hide_key else R.string.cloud_show_key
            )
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.cloud_sync_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.cloud_connect, null)
            .setNegativeButton(R.string.btn_cancel, null)

        if (existing != null) {
            builder.setNeutralButton(R.string.cloud_disconnect) { _, _ ->
                mainHandler.removeCallbacks(autoSyncRunnable)
                isAuthExpired = false
                hasPromptedAuthThisSession = false
                syncStore.clear()
                setSyncStatus(getString(R.string.cloud_local))
                Toast.makeText(this, R.string.cloud_disconnected, Toast.LENGTH_SHORT).show()
            }
        }

        val dialog = builder.create()
        isCloudSyncDialogShowing = true
        dialog.setOnDismissListener {
            isCloudSyncDialogShowing = false
        }
        dialog.setOnShowListener {
            val connectBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            connectBtn.setOnClickListener {
                val rawUrl = dialogBinding.etWorkerUrl.text?.toString().orEmpty().trim()
                val rawKey = dialogBinding.etSyncKey.text?.toString().orEmpty().trim()
                val autoSync = dialogBinding.cbAutoSync.isChecked

                if (rawUrl.isEmpty() || rawKey.isEmpty()) {
                    dialogBinding.tvSyncStatusMessage.isVisible = true
                    dialogBinding.tvSyncStatusMessage.text = getString(R.string.cloud_fields_required)
                    return@setOnClickListener
                }

                val normalizedUrl = CloudSyncClient.normalizeBaseUrl(rawUrl)
                if (normalizedUrl == null) {
                    dialogBinding.tvSyncStatusMessage.isVisible = true
                    dialogBinding.tvSyncStatusMessage.text = "URL must use HTTPS (e.g. https://...workers.dev)"
                    return@setOnClickListener
                }

                connectBtn.isEnabled = false
                dialogBinding.tvSyncStatusMessage.isVisible = true
                dialogBinding.tvSyncStatusMessage.text = getString(R.string.cloud_testing)

                syncExecutor.execute {
                    val health = CloudSyncClient.checkHealth(normalizedUrl, rawKey)
                    mainHandler.post {
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@post
                        connectBtn.isEnabled = true
                        when (health) {
                            is SyncResult.Success -> {
                                isAuthExpired = false
                                hasPromptedAuthThisSession = false
                                syncStore.saveCredentials(normalizedUrl, rawKey, autoSync)
                                setSyncStatus(getString(R.string.cloud_synced))
                                Toast.makeText(this, R.string.cloud_connected, Toast.LENGTH_SHORT).show()
                                dialog.dismiss()
                            }
                            is SyncResult.Error -> {
                                dialogBinding.tvSyncStatusMessage.text = health.message
                            }
                            is SyncResult.Conflict -> Unit
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCloudNotesDialog() {
        val creds = syncStore.getCredentials()
        if (creds == null) {
            Toast.makeText(this, R.string.cloud_not_configured, Toast.LENGTH_SHORT).show()
            showCloudSyncDialog()
            return
        }

        val loadingDialog = AlertDialog.Builder(this)
            .setTitle(R.string.cloud_load_title)
            .setMessage(R.string.cloud_loading)
            .setCancelable(false)
            .show()

        syncExecutor.execute {
            val result = CloudSyncClient.listNotes(creds.workerUrl, creds.syncKey)
            mainHandler.post {
                loadingDialog.dismiss()
                if (isFinishing || isDestroyed) return@post
                when (result) {
                    is SyncResult.Success -> {
                        setSyncStatus(getString(R.string.cloud_synced))
                        displayCloudNotesPicker(creds.workerUrl, creds.syncKey, result.data)
                    }
                    is SyncResult.Error -> {
                        if (result.code == 401) {
                            handleAuthFailure(promptUser = true)
                        } else {
                            setSyncStatus(getString(R.string.cloud_offline))
                            Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                        }
                    }
                    is SyncResult.Conflict -> Unit
                }
            }
        }
    }

    private fun displayCloudNotesPicker(
        workerUrl: String,
        syncKey: String,
        notes: List<CloudNoteSummary>
    ) {
        if (notes.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.cloud_load_title)
                .setMessage(R.string.cloud_empty)
                .setPositiveButton(R.string.btn_ok, null)
                .show()
            return
        }

        val formatter = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        val labels = notes.map { note ->
            val dateStr = if (note.updatedAt > 0L) formatter.format(Date(note.updatedAt)) else ""
            "${note.title}  •  ${note.charCount} chars  •  $dateStr"
        }.toTypedArray()

        val listDialog = AlertDialog.Builder(this)
            .setTitle(R.string.cloud_load_title)
            .setItems(labels) { _, which ->
                loadCloudNote(workerUrl, syncKey, notes[which].id)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .create()

        listDialog.setOnShowListener {
            listDialog.listView?.setOnItemLongClickListener { _, _, position, _ ->
                val target = notes[position]
                listDialog.dismiss()
                confirmDeleteCloudNote(workerUrl, syncKey, target)
                true
            }
        }
        listDialog.show()
    }

    private fun loadCloudNote(workerUrl: String, syncKey: String, noteId: String) {
        setSyncStatus(getString(R.string.cloud_syncing))
        syncExecutor.execute {
            val result = CloudSyncClient.getNote(workerUrl, syncKey, noteId)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                when (result) {
                    is SyncResult.Success -> {
                        val remote = result.data
                        setSyncStatus(getString(R.string.cloud_synced))
                        val existingIdx = tabs.indexOfFirst { it.cloudId == remote.id || it.id == remote.id }
                        if (existingIdx != -1) {
                            val existingTab = tabs[existingIdx]
                            if (existingTab.isCloudDirty && existingTab.content != TextMetrics.normalizeToLf(remote.content)) {
                                switchToTab(existingIdx)
                                showCloudConflictDialog(existingTab, remote)
                            } else {
                                applyRemoteNoteToTab(existingTab, remote)
                                switchToTab(existingIdx)
                            }
                        } else {
                            val reuseCurrent = tabs.size == 1 &&
                                activeTab().uriString == null &&
                                activeTab().cloudId == null &&
                                activeTab().content.isEmpty() &&
                                !activeTab().isDirty
                            if (reuseCurrent) {
                                applyRemoteNoteToTab(activeTab(), remote)
                            } else {
                                val created = createNewTab(
                                    title = remote.title,
                                    content = TextMetrics.normalizeToLf(remote.content),
                                    encoding = remote.encoding,
                                    lineEnding = remote.lineEnding,
                                    markAsDirty = false,
                                    switchToNew = true
                                )
                                created.cloudId = remote.id
                                created.updatedAtMs = remote.updatedAt
                                created.lastSyncedAtMs = remote.updatedAt
                                Toast.makeText(
                                    this,
                                    getString(R.string.cloud_loaded_toast, remote.title),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    is SyncResult.Error -> {
                        if (result.code == 401) {
                            handleAuthFailure(promptUser = true)
                        } else {
                            setSyncStatus(getString(R.string.cloud_offline))
                            Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                        }
                    }
                    is SyncResult.Conflict -> Unit
                }
            }
        }
    }

    private fun confirmDeleteCloudNote(
        workerUrl: String,
        syncKey: String,
        note: CloudNoteSummary
    ) {
        AlertDialog.Builder(this)
            .setTitle(R.string.cloud_delete_title)
            .setMessage(getString(R.string.cloud_delete_msg, note.title))
            .setPositiveButton(R.string.cloud_delete_btn) { _, _ ->
                setSyncStatus(getString(R.string.cloud_syncing))
                syncExecutor.execute {
                    val result = CloudSyncClient.deleteNote(workerUrl, syncKey, note.id)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        when (result) {
                            is SyncResult.Success -> {
                                setSyncStatus(getString(R.string.cloud_synced))
                                tabs.filter { it.cloudId == note.id }.forEach {
                                    it.cloudId = null
                                    it.lastSyncedAtMs = 0L
                                }
                                Toast.makeText(
                                    this,
                                    getString(R.string.cloud_deleted_toast, note.title),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is SyncResult.Error -> {
                                if (result.code == 401) {
                                    handleAuthFailure(promptUser = true)
                                } else {
                                    setSyncStatus(getString(R.string.cloud_offline))
                                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                                }
                            }
                            is SyncResult.Conflict -> Unit
                        }
                    }
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    // endregion

    companion object {
        private const val AUTO_SYNC_DEBOUNCE_MS = 2500L
        private const val AUTO_PULL_MIN_INTERVAL_MS = 5000L
    }
}
