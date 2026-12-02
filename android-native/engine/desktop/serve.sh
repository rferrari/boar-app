#!/usr/bin/env bash
# Starts a llama-server (a CUDA build) for DesktopRunner's server backend (BOAR_DESKTOP_SERVER) and waits until it's ready.
# usage: LLAMA_SERVER=/path/to/llama-server engine/desktop/serve.sh <gguf> <port> [ngl]
# Stop it with: kill "$(cat "${TMPDIR:-/tmp}/boar-serve-<port>.pid")"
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
if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then echo "port $port is in use: pick another" >&2; exit 1; fi
if [ -f "$bindir/libggml-cuda.so" ] && ldd "$bindir/libggml-cuda.so" | grep -q "not found"; then
  echo "CUDA libraries missing: set LLAMA_CUDART to the folder with cudart and cublas" >&2; exit 1
fi
free_mb=$(nvidia-smi --query-gpu=memory.free --format=csv,noheader,nounits | head -1 | tr -d ' ')
model_mb=$(( $(stat -c %s "$gguf") / 1048576 ))
if [ -z "$ngl" ] && [ "$free_mb" -gt $(( model_mb + 1024 )) ]; then ngl=99; fi
# Not enough for every layer and no ngl given: llama-server's --fit picks the layers that fit, 512 MiB to spare.
if [ -n "$ngl" ]; then gpu=(-ngl "$ngl"); else gpu=(--fit on --fit-target 512); fi
tmp="${TMPDIR:-/tmp}"
log="$tmp/boar-serve-$port.log"; pidf="$tmp/boar-serve-$port.pid"
echo "free VRAM ${free_mb} MiB, model ${model_mb} MiB, ${gpu[*]}, log $log"
# One slot (-np 1) and prompt caching, like BOAR's single session that reuses the cached prefix; context 4096 as the phone.
nohup "$bin" -m "$gguf" --host 127.0.0.1 --port "$port" "${gpu[@]}" -c 4096 -np 1 --no-webui > "$log" 2>&1 &
echo $! > "$pidf"
for _ in $(seq 1 120); do
  if curl -sf "http://127.0.0.1:$port/health" >/dev/null 2>&1; then
    grep -iE "offloaded .* layers to GPU|fit.*ngl|n_gpu_layers" "$log" | tail -2 || true
    echo "ready: http://127.0.0.1:$port (pid $(cat "$pidf"))"; exit 0
  fi
  kill -0 "$(cat "$pidf")" 2>/dev/null || { echo "llama-server exited:" >&2; tail -20 "$log" >&2; exit 1; }
  sleep 1
done
echo "not ready after 120 s, see $log" >&2; exit 1
