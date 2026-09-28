# Sakura Vision Bridge Phase A

Mate 8 截图裁剪 -> macOS Vision OCR -> Sakura v3.7 Translation Middleware -> 中文。

## Phase A

- Vision OCR 排序 + 视觉换行的逻辑合并
- Sakura v3.7 固定 System/User Prompt 骨架
- temperature=0.3 / top_p=0.8，失败后 temperature=0.2 重试一次
- 按 X-Game-ID + X-Session-ID + X-Scene-ID 隔离最近译文 History
- 空输出、额外说明、逻辑行数、日文假名残留、长度比例校验
- POST /reset-context 清空当前会话上下文
- 自动模式先 OCR 比较文本，未变化不调用 Sakura
- /translate-image 返回 changed / ocr_text / translation / meta
- Phase A.002：严格重试要求放到 [Input] 之前，并检测 PROMPT_ECHO；两次均未完全通过时选择更可信的结果，不再无条件返回第二次结果

## 启动

```bash
cp .env.example .env
./build.sh
./run.sh
```

## 自动模式请求头

APK 会发送 X-Game-ID、X-Session-ID、X-Scene-ID、X-Context-Enabled、X-Auto-Mode 和 X-Force-Retranslate。

同一 Session/Scene 中，自动模式 OCR 文本与上次成功翻译完全相同（忽略空白）时，Bridge 返回 changed=false，不会再次调用 Sakura。
