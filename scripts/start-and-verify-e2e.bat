@echo off
REM ============================================================
REM  AI 业务可观测全栈 + 新版全量 Seed + 手机端/观测端 Playwright 验证
REM  用法：
REM    start-and-verify-e2e.bat              -- demo-prom + Agent（规则模式）
REM    start-and-verify-e2e.bat prom key    -- demo-prom + Agent（带 LLM Key）
REM    start-and-verify-e2e.bat sql          -- demo-sql（无 Prometheus）
REM    start-and-verify-e2e.bat prom noagent -- demo-prom + 不启动 Agent（仅可观测基础设施）
REM ============================================================

setlocal enabledelayedexpansion

REM 本脚本只保留旧参数兼容，实际工作统一交给 run-full-ui-e2e.ps1。
set "REPO_ROOT=%~dp0.."
set "RUNNER=%~dp0run-full-ui-e2e.ps1"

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
echo   AI 业务可观测全栈 + 新版全量 UI E2E 验证
echo   Profile: %PROFILE%  Agent: !START_AGENT!  API Key: %API_KEY%
echo ============================================================

REM ── 统一入口 ──
if "%API_KEY%"=="" (
  if /i "%START_AGENT%"=="$false" (
    powershell -NoProfile -ExecutionPolicy Bypass -File "%RUNNER%" -Profile %PROFILE% -StartAgent:$false -SkipSeed
  ) else (
    powershell -NoProfile -ExecutionPolicy Bypass -File "%RUNNER%" -Profile %PROFILE%
  )
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%RUNNER%" -Profile %PROFILE% -AgentApiKey "%API_KEY%"
)

if errorlevel 1 (
  echo [ERROR] 新版全量 E2E 失败，请检查 tmp\test\ 与 output\audit\observability\stack-logs\
  pause
  exit /b 1
)

echo.
echo ============================================================
echo   验证通过。全栈仍在运行；停止服务请运行:
echo   powershell -File observability\scripts\stop-observability-stack.ps1
echo ============================================================
echo.
pause
