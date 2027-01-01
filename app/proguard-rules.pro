# Keep Kotlin/AndroidX stack trace line numbers readable with mapping.txt
-keepattributes SourceFile,LineNumberTable
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
