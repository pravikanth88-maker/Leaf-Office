# JNA and the UniFFI-generated bindings are reached reflectively from native code.
-dontwarn java.awt.**
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.leafoffice.core.engine.ffi.** { *; }
