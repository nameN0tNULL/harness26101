# Sakura Vision Bridge Phase A Fast

Mate 8 截图裁剪 -> macOS Vision OCR -> Sakura v3.7 Translation Middleware -> 中文。

## Fast 重构

- Vision OCR 仍使用 `.accurate`，优先保证 Galgame 小字/描边字识别质量。
- System/User Prompt 压缩，减少本地模型每次请求的 prefill。
- History 默认从 6 条降到最近 3 条，并限制总计约 600 字。
- `max_tokens` 根据原文长度动态计算，默认上限 512；短对白通常只给 128~256。
- 只在空输出、Prompt 回显或明显存在大量未翻译日文时进行第二次完整模型调用。
- 行数和长度异常默认只记 warning，不再为了轻微格式问题把延迟翻倍。
- 保留 A.002 的 Prompt 回显检测与二次结果择优。
- 返回详细延迟：
  - `ocr_ms`
  - `model_first_ms`
  - `retry_ms`
  - `validation_ms`
  - `total_ms`
  - `max_tokens`

## 启动

```bash
cp .env.example .env
# 编辑 .env
./build.sh
./run.sh
```

默认实时参数：

```bash
TEMPERATURE=0.3
RETRY_TEMPERATURE=0.2
TOP_P=0.8
MAX_TOKENS=512
HISTORY_MAX_ENTRIES=3
HISTORY_MAX_CHARS=600
PROMPT_VERSION="sakura-v3.7-mw-phase-a-fast-001"
```

## 自测工具

所有工具都保留在包内，不依赖 APK。

### 1. Bridge 健康检查

```bash
./health.sh
```

### 2. 单独验证 macOS Vision OCR

```bash
./test-vision-only.sh ~/Desktop/jp.jpg
```

这一步不经过 Bridge，也不调用 Sakura。

### 3. 完整图片链路

```bash
./test-image.sh ~/Desktop/jp.jpg
```

会输出 `ocr_text`、`translation` 和完整 `meta`。

### 4. 延迟基准

```bash
./benchmark.sh ~/Desktop/jp.jpg 3
```

示例：

```text
run  ocr_ms   model_ms    retry_ms validation_ms total_ms max_tokens retry
1    160      1880        0        0             2070     128        0
2    145      820         0        0             985      128        0
3    148      810         0        0             979      128        0
```

第一次明显慢、后两次快，通常表示模型冷启动；若 `retry_ms` 经常非 0，则说明质量校验仍在触发二次推理。

### 5. 环境诊断

```bash
./diagnose.sh
```

检查二进制、进程、8090 监听、/health，以及上游 OpenAI-compatible 服务端口。

### 6. 清空测试上下文

```bash
./reset-context.sh
# 或指定 game/session/scene
./reset-context.sh gameA sessionA sceneA
```

## 自动翻译

APK 自动模式仍然每 2 秒截图做 Vision OCR。OCR 文本与当前 Session/Scene 上一次成功翻译相同（忽略空白）时返回 `changed=false`，不会调用 Sakura。
