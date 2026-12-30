-dontwarn org.apache.commons.compress.**
-dontwarn org.slf4j.**
-dontwarn org.osgi.framework.**
-keep class com.mc.fuwuqi.** { *; }
# tar.xz / tar.gz 解压链必须保留，否则首次下载 JRE / rootfs 会失败
-keep class org.apache.commons.compress.archivers.ArchiveStreamFactory { *; }
-keep class org.apache.commons.compress.compressors.CompressorStreamFactory { *; }
-keep class org.apache.commons.compress.archivers.tar.** { *; }
-keep class org.apache.commons.compress.compressors.xz.** { *; }
-keep class org.apache.commons.compress.compressors.gzip.** { *; }
