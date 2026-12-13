# Keep the root shell library intact (it reflects on su internals).
-keep class com.topjohnwu.** { *; }
-dontwarn com.topjohnwu.**
