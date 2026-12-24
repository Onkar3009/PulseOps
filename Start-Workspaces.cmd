@echo off
setlocal
cd /d "%~dp0"
set "BIND=127.0.0.1"
set "PORT=8093"
set "DATA=data\portal"
set "WORKSPACES="
set "DEMO=true"
set "SECURE_COOKIE=false"
set "WEBHOOK_URL="
set "MINIVEC_URL="
javac -encoding UTF-8 -d out\portal src\Pulse.java src\Portal.java src\PortalStore.java
if errorlevel 1 goto end
echo Team signup and sign-in: http://127.0.0.1:8093/account
java -cp out\portal Portal --open
:end
pause
