#!/usr/bin/env bash
# Starts a llama-server (a CUDA build) for DesktopRunner's server backend (BOAR_DESKTOP_SERVER) and waits until it's ready.
# usage: LLAMA_SERVER=/path/to/llama-server engine/desktop/serve.sh <gguf> <port> [ngl]
# Stop it with: kill "$(cat "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/boar-serve-<port>.pid")"
# Without ngl: every layer when the model plus ~1 GB (context 4096 KV, buffers) fits in the free VRAM, else as many as
# llama-server's --fit places (it prints them). Refuses a port that is already in use, so it never touches another server.
# LLAMA_CUDART: the folder with the CUDA runtime libraries (cudart, cublas) when they ship beside the build rather than
# system-wide; it goes on LD_LIBRARY_PATH. Without them llama-server silently runs on the CPU, so this checks first.
set -euo pipefail
[ $# -ge 2 ] || { echo "usage: LLAMA_SERVER=... $0 <gguf> <port> [ngl]" >&2; exit 2; }
gguf="$(realpath "$1")"; port="$2"; ngl="${3:-}"
bin="${LLAMA_SERVER:?set LLAMA_SERVER to a llama-server binary built with CUDA}"
bindir="$(dirname "$bin")"
export LD_LIBRARY_PATH="$bindir${LLAMA_CUDART:+:$LLAMA_CUDART}${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
# Its lock, log and PID file: the user's runtime folder (private), else TMPDIR, else /tmp.
tmp="${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}"
log="$tmp/boar-serve-$port.log"; pidf="$tmp/boar-serve-$port.pid"
# One start per port at a time: two runs can't both pass the port check and overwrite each other's PID file.
exec 9>"$tmp/boar-serve-$port.lock"
flock -n 9 || { echo "another serve.sh is starting on port $port" >&2; exit 1; }
if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then echo "port $port is in use: pick another" >&2; exit 1; fi
if [ -f "$bindir/libggml-cuda.so" ] && ldd "$bindir/libggml-cuda.so" | grep -q "not found"; then
  echo "CUDA libraries missing: set LLAMA_CUDART to the folder with cudart and cublas" >&2; exit 1
fi
# The free memory of the GPU the server will use: the first one CUDA_VISIBLE_DEVICES names, else GPU 0.
gpu_id="${CUDA_VISIBLE_DEVICES:-0}"; gpu_id="${gpu_id%%,*}"
free_mb=$(nvidia-smi -i "$gpu_id" --query-gpu=memory.free --format=csv,noheader,nounits | head -1 | tr -d ' ')
model_mb=$(( $(stat -c %s "$gguf") / 1048576 ))
if [ -z "$ngl" ] && [ "$free_mb" -gt $(( model_mb + 1024 )) ]; then ngl=99; fi
# Not enough for every layer and no ngl given: llama-server's --fit picks the layers that fit, 512 MiB to spare.
if [ -n "$ngl" ]; then gpu=(-ngl "$ngl"); else gpu=(--fit on --fit-target 512); fi
echo "free VRAM ${free_mb} MiB, model ${model_mb} MiB, ${gpu[*]}, log $log"
# One slot (-np 1) and prompt caching, like BOAR's single session that reuses the cached prefix; context 4096 as the phone.
nohup "$bin" -m "$gguf" --host 127.0.0.1 --port "$port" "${gpu[@]}" -c 4096 -np 1 --no-webui > "$log" 2>&1 9>&- &
pid=$!
# A server that didn't come up is stopped, so it doesn't keep the GPU memory or the port.
# Until it is ready and its PID is saved, any exit (an error, Ctrl-C) stops it too.
stop_child() { kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; }
trap stop_child EXIT INT TERM
fail() { echo "$1" >&2; exit 1; }
deadline=$(( SECONDS + 120 ))
while [ "$SECONDS" -lt "$deadline" ]; do
  if curl -sf --max-time 5 "http://127.0.0.1:$port/health" >/dev/null 2>&1; then
    echo "$pid" > "$pidf"
    trap - EXIT INT TERM
    grep -iE "offloaded .* layers to GPU|fit.*ngl|n_gpu_layers" "$log" | tail -2 || true
    echo "ready: http://127.0.0.1:$port (pid $pid)"; exit 0
  fi
  kill -0 "$pid" 2>/dev/null || { tail -20 "$log" >&2; fail "llama-server exited (log above)"; }
  sleep 1
done
fail "not ready after 120 s, see $log"
