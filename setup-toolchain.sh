#!/usr/bin/env bash
set -euo pipefail
ROOT="$HOME/.hermes/va"
mkdir -p "$ROOT"
cd "$ROOT"

echo "== JDK"
tar -xzf "$HOME/.hermes/cache/scratch/toolchain/jdk.tar.gz" -C "$ROOT"
JDK=$(ls -d "$ROOT"/jdk-* | head -1)
echo "JDK=$JDK"

echo "== cmdline-tools"
mkdir -p "$ROOT/sdk/cmdline-tools"
unzip -q -o "$HOME/.hermes/cache/scratch/toolchain/cmdline-tools.zip" -d "$ROOT/sdk/cmdline-tools"
rm -rf "$ROOT/sdk/cmdline-tools/latest"
mv "$ROOT/sdk/cmdline-tools/cmdline-tools" "$ROOT/sdk/cmdline-tools/latest"

export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$ROOT/sdk/cmdline-tools/latest/bin:$PATH"
export ANDROID_HOME="$ROOT/sdk"
export ANDROID_SDK_ROOT="$ROOT/sdk"

echo "== sdkmanager packages"
yes | sdkmanager --sdk_root="$ROOT/sdk" --licenses >/dev/null 2>&1 || true
sdkmanager --sdk_root="$ROOT/sdk" "platform-tools" "platforms;android-34" "build-tools;34.0.0"

echo "== piper"
curl -fsSL -o piper.tgz https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_linux_x86_64.tar.gz
tar -xzf piper.tgz
curl -fsSL -o voice.onnx "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/amy/medium/en_US-amy-medium.onnx"
curl -fsSL -o voice.onnx.json "https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/amy/medium/en_US-amy-medium.onnx.json"

echo "== whisper.cpp"
if [ ! -d whisper.cpp ]; then git clone --depth 1 https://github.com/ggerganov/whisper.cpp.git; fi
cmake -S whisper.cpp -B whisper.cpp/build -DCMAKE_BUILD_TYPE=Release -DWHISPER_BUILD_TESTS=OFF >/dev/null
cmake --build whisper.cpp/build -j"$(nproc)" --target whisper-cli >/dev/null
curl -fsSL -o ggml-base.en.bin "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en.bin"

echo "== versions"
"$JDK/bin/java" -version 2>&1 | head -1
"$ROOT/sdk/build-tools/34.0.0/aapt2" version 2>&1 | head -1
"$ROOT/piper/piper" --version 2>&1 | head -1 || true
ls -la "$ROOT/whisper.cpp/build/bin/whisper-cli"
ls -la ggml-base.en.bin voice.onnx
echo TOOLCHAIN_DONE
