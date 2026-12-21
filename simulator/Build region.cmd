@echo off
setlocal
set "JAVA=java.exe"
if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA=%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe"
if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
set "APP=%~dp0JourneySimulator.jar"
if not exist "%APP%" set "APP=%~dp0build\libs\JourneySimulator.jar"
"%JAVA%" -cp "%APP%" com.carmaps.RegionBuilder
if errorlevel 1 pause
