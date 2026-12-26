@echo off
rem Starts the CraftPhone server for this computer only. Accounts and messages are kept in the "data" folder beside this file.
rem To let other people connect, follow deployment/relay/README.md instead of changing this file.
title CraftPhone server
cd /d "%~dp0"
where java >nul 2>nul || (echo Java 21 is needed: https://adoptium.net & pause & exit /b 1)
echo In the phone: Settings, Account server, http://localhost:8080   (http, not https)
echo Keep this window open while you play. Close it to stop the server.
java -jar craftphone-backend.jar --server.address=127.0.0.1
echo The server has stopped.
pause
