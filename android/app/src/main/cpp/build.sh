#!/bin/bash
# Compila libwolfmovie.so (android/app/src/main/cpp) para los dos tipos de telefono y pone al lado el FFmpeg de la app.
# Antes: kirikiri/ffmpeg/compilar.bat android  y  compilar.bat android32.
set -e
export MSYS_NO_PATHCONV=1
T=/path/to/android-sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin; S=/path/to/wolfrium/android/app/src/main/cpp; L=/path/to/wolfrium/android/launcher/src/main/jniLibs
K=/path/to/wolfrium/android/kirikiri/jniLibs/arm64-v8a
uno() {  # tipo destino carpeta-de-ffmpeg
  mkdir -p $L/$1
  $T/clang.exe --target=$2 -O2 -fPIC -shared -fvisibility=hidden -Wall -Wno-parentheses -Wl,-z,max-page-size=16384 -Wl,--build-id=none -Wl,--no-undefined -s \
    -I$3 $S/movie.c $S/movie_jni.c -o $L/$1/libwolfmovie.so -L$3/salida -lavformat -lavcodec -lavutil -ljnigraphics -lm
}
cp /path/to/ffmpeg/android/salida/*.so $K/   # las mismas para Kirikiri y para los videos de WOLF
uno arm64-v8a aarch64-linux-android26 /path/to/ffmpeg/android
if [ "$1" != 64 ]; then uno armeabi-v7a armv7a-linux-androideabi26 /path/to/ffmpeg/android32; cp /path/to/ffmpeg/android32/salida/*.so $L/armeabi-v7a/; fi
ls -la $L/* ; for f in $L/*/libwolfmovie.so; do $T/llvm-readelf.exe -d --dyn-syms $f | grep -E "NEEDED|Java_"; done
