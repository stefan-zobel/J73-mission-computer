@echo off
rem Flies a flight:  scripts\fly.cmd nominal [--live] [--interp]
rem With --live the flight runs in real time and the cockpit is on http://localhost:8073/ meanwhile.
rem Needs the classes of this project (mvnw -q compile) and the J73-jvm tool: the jar in J73_JAR,
rem or ..\J73-jvm\target\j73-jvm.jar.
setlocal
set "HERE=%~dp0.."
if "%J73_JAR%"=="" set "J73_JAR=%HERE%\..\J73-jvm\target\j73-jvm.jar"
set "JAVA=java"
if not "%JAVA_HOME%"=="" set "JAVA=%JAVA_HOME%\bin\java"
set "FLIGHT=%~1"
if "%FLIGHT%"=="" set "FLIGHT=nominal"
set "JVM="
set "BACKEND="
:options
shift
if "%~1"=="" goto run
if "%~1"=="--live" set "JVM=%JVM% -Dmc.http=8073"
if "%~1"=="--interp" set "BACKEND=--backend interp"
goto options
:run
cd /d "%HERE%"
"%JAVA%" %JVM% -cp "%J73_JAR%;%HERE%\target\classes" org.j73.cli.J73 run --profile profiles\mil1750a.properties %BACKEND% ofp\mc.jov ofp\busdef.jov ofp\icd.jov ofp\state.jov ofp\plan.jov ofp\procs.jov ofp\util.jov ofp\recorder.jov ofp\busio.jov ofp\nav.jov ofp\guide.jov ofp\modes.jov ofp\fuel.jov ofp\display.jov -- %FLIGHT%
