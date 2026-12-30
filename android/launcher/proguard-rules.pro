# Wolfrium release: R8 shrinks and renames the code (harder to read once decompiled).

# The web interface (assets/ui/sheet.html) calls these by name through window.WolfriumHost.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# Readable crash reports: line numbers stay, decoded with build/outputs/mapping/release/mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 7-Zip-JBinding: the native library calls these classes and methods by name.
-keep class net.sf.sevenzipjbinding.** { *; }

# Kirikiri: libSDL3.so and libkrkrz.so call these classes and methods by name.
-keep class org.libsdl.app.** { *; }
-keep class jp.wamsoft.krkrz.KrkrzActivity { *; }
-keepclassmembers class org.wolfrium.kirikiri.JuegoActivity { native <methods>; static void recibeMenu(java.lang.String); static void teclado(boolean, int, int); static java.lang.String pideTexto(java.lang.String, java.lang.String, java.lang.String); }
-keepnames class org.wolfrium.kirikiri.JuegoActivity
-dontwarn org.libsdl.app.**
