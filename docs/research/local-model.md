# Local on-device model for tool calling

Decision: FunctionGemma 270M (Mobile Actions), via LiteRT-LM, CPU backend.

## Candidate comparison (Nov 2026)

| Model | Params | Size int8 | Tool calling | Notes |
|---|---|---|---|---|
| FunctionGemma 270M Mobile Actions | 270M | 289 MB `.litertlm` | native, 7 tools | 99.67% token acc on mobile-actions test set; Gemma license |
| Gemma 3 270M IT | 270M | ~270 MB | prompt-format only | weaker, base model often fails mobile calls |
| Qwen3 0.6B | 0.6B | ~600 MB | native JSON tools | better generalization, ~2x latency and RAM |
| Qwen3 1.7B | 1.7B | ~1.7 GB | native | too heavy for a launcher background service |
| Gemma 3 1B IT | 1B | ~1 GB | prompt-format | fallback if 270M quality fails |

## Shipping details

- Dependency: `implementation("com.google.ai.edge.litertlm:litertlm-android:latest.release")`
- API: `Engine(EngineConfig(modelPath, backend = Backend.CPU()))`, `engine.createConversation(ConversationConfig(tools = ...))`
- `engine.initialize()` takes up to ~10 s — must run on a background thread, never on the home screen path.
- Model file: download on first launch (~289 MB) into `filesDir`, do not bundle in the APK. Play Asset Delivery later if it must ship with the app.
- Files: `litert-community/functiongemma-270m-ft-mobile-actions/mobile_actions_q8_ekv1024.litertlm`
- KV cache is 1024 tokens: keep the system prompt tiny, no chat history.

## Output format

```
<start_function_call>call:create_calendar_event{title:"Lunch",start_time:"2026-11-14T12:00:00"}<end_function_call>
```

Parser: split on `call:`, name before `{`, args inside `{}`.

Required system prompt (developer role): "You are a model that can do function calling with the following functions" plus the current date/time.

## Constraints

- Stock model only knows: flashlight on/off, create_contact, send_email, show_map, open_wifi_settings, create_calendar_event. It does not know `open_app`, `send_sms`, `send_whatsapp`, `set_alarm`.
- English training data. Spanish input will degrade.
- Fine-tuning is the path: gemma-cookbook Colab notebook `[FunctionGemma]Finetune_FunctionGemma_270M_for_Mobile_Actions_with_Hugging_Face` trainable in ~20 min on a free/cheap GPU, then `ai-edge-torch` conversion needs Linux x86_64 (Docker on macOS).

## Router design

1. Wake word (local) -> STT.
2. Local 270M: is this a device action? Emits `call:...` or `call:no_op` / asks for help.
3. Device action -> execute locally, no network, $0.
4. Not a device action -> OpenRouter streaming (needs internet).
5. If local model is unsure (bad parse, low confidence) -> cloud.

## Spanish

Yes, with fine-tuning. FunctionGemma-270M is a Gemma 3 270M derivative, so the tokenizer already covers Spanish; only the training data was English. Plan: translate the `google/mobile-actions` prompts to Spanish (10k rows, cheap) and add our own schemas, ~20 min GPU run, same notebook.

Capacity is the real limit, not the language: keep the tool list under ~20, one-line descriptions, no chat history, no prose output.

## Escalation contract

The local model only extracts intent and slots. It never writes user-facing text and never needs to know Amelia's number.

```json
{"action": "send_message", "contact": "Amelia", "text": "ya voy", "needs": "cloud"}
```

- `needs: "local"` -> execute in the app (open_app, flashlight, alarm, call, wifi).
- `needs: "cloud"` -> hand the slots to OpenRouter, which resolves the contact, writes the text and drives multi-step work.
- Unparseable output -> treat as `needs: "cloud"`.

Same tool schemas serve both paths: the app executes them, the cloud model only sees their JSON description.

## Risks

- 289 MB download on first run; needs a progress UI and a resumable download.
- 270M with 1024-token KV cache is a router, not an assistant: never let it write user-facing prose.
- Gemma Terms of Use apply (allowed commercial use, prohibited-use list).
