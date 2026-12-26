"""Start one isolated C adapter and/or Vite. Platform and business services are separate."""
from stack import addr, base, git, os, secret, start, sys, time, w, Path
ui=git/"mobile-ai-life-bank-webapp"
mode=sys.argv[1]
port={"observe":29614,"offline":29644,"intent":29646,"baseline":29648}[mode]
if mode in ("observe","offline"):
    start(mode,port,[sys.executable,"-B","-m","gateway"],ui,
          GATEWAY_PORT=str(port), GATEWAY_MODE=mode, DEMO_USER_ID="00001",
          DEMO_USERS=",".join(f"{i:05}" for i in range(1,13)),
          ALLOWED_ORIGINS=f"http://127.0.0.1:{port+1}",DATA_DIR=str(w/mode),
          INTENT_URL="http://127.0.0.1:29611/api/bank/chat/stream",
          OBS_BASE_URL=base,OBS_COLLECTOR_URL="http://127.0.0.1:29608",
          OBS_INGEST_TOKEN=secret("ingest") if mode=="observe" else "")
if "gateway" not in sys.argv:
    start(mode+"-ui",port+1,["node","node_modules/vite/bin/vite.js","--host",addr,"--port",str(port+1),"--strictPort"],w/"baseline" if mode=="baseline" else ui,
          VITE_GATEWAY=f"http://127.0.0.1:{port if mode in ('observe','offline') else 29611}",
          VITE_MOCK="http://127.0.0.1:29629",VITE_ADAPTER_MODE=mode,
          VITE_DEMO_USERS="00001,00002,00003" if mode=='observe' else "")
