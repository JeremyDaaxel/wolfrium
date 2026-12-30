@echo off
rem compilar.bat android^|android32^|pc   (compilar.sh con el compilador de Visual Studio en el entorno; el de Android tambien lo usa para sus herramientas)
call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat" >nul
"C:\Program Files\Git\bin\bash.exe" /path/to/wolfrium/kirikiri/ffmpeg/compilar.sh %1
