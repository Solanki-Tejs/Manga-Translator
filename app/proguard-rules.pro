# Strip verbose/debug logging calls in release builds.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
