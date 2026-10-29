#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""向目标进程组投递 CTRL_BREAK（2026-10-28 修正）。

前提：目标由 col-console-launch.py 创建（自带控制台 + CREATE_NEW_PROCESS_GROUP，组 id = pid）。
机制：AttachConsole(目标) → GenerateConsoleCtrlEvent(CTRL_BREAK_EVENT, 组id)。
Go runtime 将 CTRL_BREAK 视为 os.Interrupt → otelcol 优雅退出并 flush。

用法：python col-console-stop.py <pid>
退出码：0=已投递；2=AttachConsole 失败；3=投递失败。
"""
import ctypes
import sys

pid = int(sys.argv[1])
CTRL_BREAK_EVENT = 1
k = ctypes.windll.kernel32
k.FreeConsole()  # 若调用方已附带控制台先脱离（未附带时失败无害）
if not k.AttachConsole(pid):
    print(f'attach-fail err={ctypes.GetLastError()}')
    sys.exit(2)
k.SetConsoleCtrlHandler(None, True)  # 自身忽略 CTRL+C（CTRL_BREAK 仅投递给目标进程组）
ok = k.GenerateConsoleCtrlEvent(CTRL_BREAK_EVENT, pid)
print('sent' if ok else f'send-fail err={ctypes.GetLastError()}')
sys.exit(0 if ok else 3)
