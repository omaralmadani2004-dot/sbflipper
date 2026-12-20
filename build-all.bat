@echo off
rem Builds the mod for every Minecraft version in versions\. Jars land in dist\.
cd /d "%~dp0"
for %%f in (versions\*.properties) do (
  echo === Building for Minecraft %%~nf
  call gradlew.bat build -Pmc=%%~nf || exit /b 1
)
dir /b dist
