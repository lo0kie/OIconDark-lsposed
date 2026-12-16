-keep class com.lookie.oicon.OIconDarkModule { *; }

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
