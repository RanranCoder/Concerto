@echo off
setlocal DisableDelayedExpansion
chcp 65001 >nul

rem 调用环境优先，其次载入仓库根目录 .env。
set "ENV_FILE=%~dp0.env"
if exist "%ENV_FILE%" (
    for /f "tokens=1,* delims==" %%a in ('findstr /r /b "^[A-Za-z_][A-Za-z0-9_]*=" "%ENV_FILE%"') do if not defined %%a set "%%a=%%b"
)

if not defined PAMS_PG_URL (echo 请设置 PAMS_PG_URL 并执行 PostgreSQL 迁移。 & exit /b 1)
if not defined PAMS_PG_USER set "PAMS_PG_USER=pams_runtime"
if not defined PAMS_PG_PASSWORD (echo 请设置 PostgreSQL 运行密码 PAMS_PG_PASSWORD。 & exit /b 1)
echo [1/3] 使用已迁移的 PostgreSQL 开发库。
echo [2/3] 启动后端 (http://localhost:8080)...
start "pams-backend" /D "%~dp0pams-backend" cmd /k "mvn spring-boot:run -Dspring-boot.run.profiles=dev"
echo [3/3] 启动前端 (http://localhost:3000)...
start "pams-web" /D "%~dp0pams-web" cmd /k "npm run dev"
timeout /t 15 >nul
start http://localhost:3000
