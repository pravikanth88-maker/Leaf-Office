# LiteRT-LM's native library looks up these classes and their members by name (callbacks, configs,
# exceptions), and the library ships no rules of its own. Without this, AI only breaks in release.
-keep class com.google.ai.edge.litertlm.** { *; }
