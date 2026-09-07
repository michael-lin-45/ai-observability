@echo off
REM ============================================================
REM  AI 业务可观测全栈启动 + E2E-001/002/003 验证
REM  用法：
REM    start-and-verify-e2e.bat              -- demo-prom + Agent（规则模式）
REM    start-and-verify-e2e.bat prom key    -- demo-prom + Agent（带 LLM Key）
REM    start-and-verify-e2e.bat sql          -- demo-sql（无 Prometheus）
REM    start-and-verify-e2e.bat prom noagent -- demo-prom + 不启动 Agent（仅可观测基础设施）
REM ============================================================

setlocal enabledelayedexpansion

REM 本脚本位于 scripts/，运维 ps1 在 observability/scripts/
set "REPO_ROOT=%~dp0.."
set "OBS_SCRIPTS=%REPO_ROOT%\observability\scripts"

set "PROFILE=%~1"
if "%PROFILE%"=="" set "PROFILE=prom"

set "API_KEY=%~2"
set "START_AGENT=$true"
if /i "%~2"=="noagent" (
  set "START_AGENT=$false"
  set "API_KEY="
)

echo.
echo ============================================================
echo   AI 业务可观测全栈启动 + E2E 验证
echo   Profile: %PROFILE%  Agent: !START_AGENT!  API Key: %API_KEY%
echo ============================================================

REM ── 1. 启动全栈 ──
echo.
echo [1/2] 启动可观测全栈...
if "%API_KEY%"=="" (
  if /i "%START_AGENT%"=="$false" (
    powershell -NoProfile -ExecutionPolicy Bypass -File "%OBS_SCRIPTS%\start-observability-stack.ps1" -Profile %PROFILE% -StartAgent:$false
  ) else (
    powershell -NoProfile -ExecutionPolicy Bypass -File "%OBS_SCRIPTS%\start-observability-stack.ps1" -Profile %PROFILE%
  )
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%OBS_SCRIPTS%\start-observability-stack.ps1" -Profile %PROFILE% -AgentApiKey "%API_KEY%"
)

if errorlevel 1 (
  echo [ERROR] 全栈启动失败，请检查日志: output\audit\observability\stack-logs\
  pause
  exit /b 1
)

REM ── 2. 运行 E2E 验证 ──
echo.
echo [2/2] 运行 E2E-001/002/003 验证...
if /i "%START_AGENT%"=="$false" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%OBS_SCRIPTS%\run-e2e-verification.ps1" -AgentAvailable:$false
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%OBS_SCRIPTS%\run-e2e-verification.ps1" -AgentAvailable:$true
)

echo.
echo ============================================================
echo   全栈仍在运行。停止服务请运行:
echo   powershell -File observability\scripts\stop-observability-stack.ps1
echo ============================================================
echo.
pause
