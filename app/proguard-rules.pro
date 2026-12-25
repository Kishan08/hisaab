# Strip all android.util.Log calls from release builds (never log financial data).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}

# ONNX Runtime (receipt scanning): its native code looks up these classes by name.
-keep class ai.onnxruntime.** { *; }
