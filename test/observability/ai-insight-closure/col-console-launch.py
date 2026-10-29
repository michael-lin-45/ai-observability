#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""collector 控制台启动器（2026-10-28 修正）。

为什么存在：node spawn(detached:true) 在 Windows = DETACHED_PROCESS|CREATE_NEW_PROCESS_GROUP，
目标进程【无控制台】→ CTRL_BREAK_EVENT 无从投递（1028 Owned 实证：SIGBREAK 10s 无效、
collector.log 零 shutdown 输出、最终被 SIGTERM=TerminateProcess 强杀）。
本启动器改用 CREATE_NEW_CONSOLE|CREATE_NEW_PROCESS_GROUP：目标进程自带控制台 + 独立进程组，
CTRL_BREAK 可经 AttachConsole+GenerateConsoleCtrlEvent 投递（Go runtime 视为 interrupt → 优雅退出）。

用法：python col-console-launch.py <stdout日志> <pid文件> <exit文件> <cmd...>
  - pid/exit code 落文件供 node 侧跟踪（启动器 p.wait() 常驻至目标退出，之后写 exit 文件并自退）。
  - 控制台窗口最小化不抢焦点（STARTF_USESHOWWINDOW, SW_SHOWMINNOACTIVE）。
"""
import os
import subprocess
import sys

out_path, pid_file, exit_file = sys.argv[1], sys.argv[2], sys.argv[3]
cmd = sys.argv[4:]
flags = subprocess.CREATE_NEW_CONSOLE | subprocess.CREATE_NEW_PROCESS_GROUP
si = subprocess.STARTUPINFO()
si.dwFlags |= subprocess.STARTF_USESHOWWINDOW
si.wShowWindow = 7  # SW_SHOWMINNOACTIVE
with open(out_path, 'ab') as f:
    p = subprocess.Popen(cmd, stdout=f, stderr=subprocess.STDOUT,
                         creationflags=flags, cwd=os.environ.get('AIC_CWD', '.'),
                         startupinfo=si)
    with open(pid_file, 'w', encoding='ascii') as pf:
        pf.write(str(p.pid))
    code = p.wait()
    with open(exit_file, 'w', encoding='ascii') as ef:
        ef.write(str(code))
