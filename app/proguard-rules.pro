# Keep R8 clean for release builds while stripping verbose/debug logs.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
