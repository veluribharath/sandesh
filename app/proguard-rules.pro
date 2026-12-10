# Sandesh has no crash reporting and nothing leaves the phone, so keep class and method names
# readable in any stack trace Tony pulls over adb. Shrinking and optimising still apply.
-dontobfuscate
# Keep R8 clean for release builds while stripping verbose/debug logs.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
