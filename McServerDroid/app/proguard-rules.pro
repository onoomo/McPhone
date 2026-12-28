# JNI 入口保持，避免 R8 重命名 native 方法所属类
-keep class com.mcserverdroid.runtime.PageSizeProbe { *; }
