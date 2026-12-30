#!/bin/bash
# FFmpeg reducido para los videos que Windows sabe abrir y Android no (WMV, AVI, MPEG-2, OGV...). LGPL 2.1: sin --enable-gpl ni
# --enable-nonfree, y en bibliotecas aparte que el motor abre al necesitarlas. Fuente: github.com/FFmpeg/FFmpeg, etiqueta n9.1,
# sin cambios, en /path/to/ffmpeg/src.   compilar.sh android|android32|pc
set -e
B=/path/to/ffmpeg; D=$B/$1; N=/path/to/android-sdk/ndk/28.2.13676358
export PATH="$(dirname "$(which cl)"):$(cygpath -u $N)/prebuilt/windows-x86_64/bin:$PATH"  # el link de Visual Studio, antes que el de Git
[ -d "$D" ] || cp -r $B/src "$D"
cd "$D"; mkdir -p tmp; export TMPDIR=./tmp  # rutas relativas: el make y el clang del NDK son programas de Windows
OPC=(--disable-everything --disable-autodetect --disable-programs --disable-doc --disable-network --disable-avdevice --disable-avfilter --disable-swscale --disable-swresample
  --disable-debug --disable-static --enable-shared --prefix=salida
  --enable-demuxer=asf,avi,mpegps,mpegvideo,mpegts,mov,flv,wav,xwma,mp3,ogg
  --enable-decoder=wmv1,wmv2,wmv3,vc1,mss1,mss2,msmpeg4v1,msmpeg4v2,msmpeg4v3,mpeg1video,mpeg2video,mpeg4,h263,h263i,flv,mjpeg,cinepak,indeo2,indeo3,indeo4,indeo5,msrle,msvideo1,rawvideo,huffyuv,utvideo,vp6,vp6f,theora,h264
  --enable-decoder=wmav1,wmav2,wmapro,wmalossless,wmavoice,mp1float,mp2float,mp3float,ac3,eac3,aac,adpcm_ms,adpcm_ima_wav,pcm_s16le,pcm_s16be,pcm_u8,pcm_s24le,pcm_s32le,pcm_f32le,pcm_alaw,pcm_mulaw,pcm_dvd,vorbis,opus
  --enable-parser=vc1,mpegvideo,mpeg4video,mpegaudio,h263,mjpeg,aac,ac3,vp3,vorbis,opus,h264)
if [ "$1" = android32 ]; then OPC=("${OPC[@]/--enable-decoder=wmv1*/--enable-decoder=h264,theora,mpeg1video,mpeg2video,mpeg4,msmpeg4v1,msmpeg4v2,msmpeg4v3,wmv1,wmv2,mjpeg,cinepak,msvideo1,msrle,rawvideo,h263}")  # solo los videos de WOLF
  OPC=("${OPC[@]/--enable-decoder=wmav1*/--enable-decoder=aac,mp1float,mp2float,mp3float,vorbis,opus,ac3,adpcm_ms,adpcm_ima_wav,pcm_s16le,pcm_u8}"); fi
if [ "$1" != pc ]; then
  CPU=(--arch=aarch64 --cpu=armv8-a); TT=aarch64-linux-android26; [ "$1" = android32 ] && CPU=(--arch=arm --cpu=armv7-a) && TT=armv7a-linux-androideabi26
  T=$N/toolchains/llvm/prebuilt/windows-x86_64/bin
  [ -f ffbuild/config.mak ] || ./configure "${OPC[@]}" --enable-cross-compile --host-cc="$T/clang.exe --target=x86_64-pc-windows-msvc" --host-ldflags="-fuse-ld=lld" --host-extralibs= --target-os=android "${CPU[@]}" --enable-pic \
    --cc="$T/clang.exe --target=$TT" --as="$T/clang.exe --target=$TT" --ar="$T/llvm-ar.exe" --nm="$T/llvm-nm.exe" --ranlib="$T/llvm-ranlib.exe" --strip="$T/llvm-strip.exe" \
    --extra-ldflags="-Wl,-z,max-page-size=16384 -Wl,--build-id=none"
else
  sed -i 's/\^Microsoft/Microsoft/' configure  # el Visual Studio en espanol empieza por "Compilador de..."
  [ -f ffbuild/config.mak ] || ./configure "${OPC[@]}" --toolchain=msvc --arch=x86_64 --disable-x86asm
fi
[ ffbuild/config.mak -nt libavcodec/allcodecs.o ] && make clean > /dev/null  # con cl en espanol no se rastrean las cabeceras: quedaban piezas de otra configuracion
make -j12
mkdir -p salida; find libavcodec libavformat libavutil -maxdepth 1 \( -name "*.so" -o -name "*.dll" \) -exec cp {} salida/ \;
ls -la salida
