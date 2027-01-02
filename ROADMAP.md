# Nova ProMax Roadmap (Phone-only)

Goal: Nova ko reliable personal AI companion + phone agent banane ke liye step-by-step ProMax.
Constraint: sirf phone (3.7GB RAM, 8 core, ~7.3GB free storage, no PC, no root).
Rule: har release me 1-2 features, unit tests pass, `./build-apk.sh`, device par install + test, phir OTA sync.
Current: **v2.89 (versionCode 190)** — Document studio: `document_studio` tool se Word (`.docx`), Excel (`.xlsx`), PowerPoint (`.pptx`), PDF (Hindi text support) aur resume/CV/biodata banta hai — pure-Kotlin OOXML + PdfDocument, koi Termux dependency nahi; files Downloads/Nova me save hoti hain aur shareable content URI return hota hai (WhatsApp/sharing ke liye).

## Shipped (2.37 → 2.89)
- 2.38: compact tool guide + smart tool loading (speed fix)
- 2.39–2.42: Morning Briefing, Routine Scheduler, Night Review, Notification Triage agents
- 2.43: Communication pack (notification intelligence, smart reply, email agent, call screening, Telegram/Discord, voice note transcriber)
- 2.44: Phone Automation pack (clipboard AI, macro recorder, file manager, PDF/image toolkit, screen recorder, screenshot AI, focus automation, floating bubble, share inbox)
- 2.45–2.48: chunked OTA download, auto update notification, update flow timeout retries + fallback
- 2.46: Web & Research pack (deep research, price tracker, page monitor, RSS digest, link/doc chat)
- 2.49–2.52: subscription tracker, Termux job logs/stop/restart, Security pack, Secure Vault, UPI screenshot parser, Security Recon, GitHub, Visual Memory, Study, Portfolio, Travel
- 2.53: Relationship CRM, Media Cast, Location triggers, GitHub code search, Plugin Store, Medication
- 2.54: onboarding wizard, default agent 50 steps / 600s budget
- 2.55: Agent Speed upgrade (Quick Mode, simple-goal fast path, parallel read-only tools)
- 2.56: full permission wizard with bulk runtime allow
- 2.57: Weekly Review Agent + Device Health Agent
- 2.58: Expense Agent (daily kharcha update) + Bill & Subscription Agent (due/overdue reminders)
- 2.59: Health Agent (dawai/paani/habits/sleep-workout + weekly health report) + Relationship Follow-up Agent (birthdays, follow-ups, promises, stale contacts)
- 2.60: Memory 2.0 (typed memories: person/preference/routine/event/feeling/promise/fact/episode/summary; keyword auto-recall, dedupe, pruning, digests, export/import)
- 2.61: LlmRouter upgrade (agent tasks DeepSeek-first, text/vision Gemini-first, free OpenRouter fallback, free-only mode + daily paid token budget guard)
- 2.62: Phase 0 audit (startup timing, battery/temp/thermal, crash count in Diagnostics) + wake word Hinglish variants tuning (nowa/nauva/नोव्हा etc.)
- 2.63: Live voice quality (Noise Guard toggle ab actually wired: hardware NS + software mic gate; Hinglish live-call prompt style)
- 2.64: Phase 1 finish — wake word battery saver (quiet chunks skip + Vosk idle reset) + live audio latency (240ms adaptive prebuffer, 600ms max, clean-turn shrink, Diagnostics me buffer ms)
- 2.65: Phase 3 — 3D avatar look colors (outfit/hair/eyes prefs wired to 3D model) + HomePage performance (avatar pauses on hidden tab, overlay, scroll-away, app pause; low-RAM WebGL profile)
- 2.66: Phase 4 — Call auto-reply: busy mode me known contacts ka call reject + auto-reply SMS (rate-limit 10 min/number), Settings toggle, auto_reply tool calls_on/calls_off + status
- 2.67: Phase 5 — Security/privacy audit: cloud backup off (allowBackup + dataExtractionRules), BootReceiver exported off, WebView file/content access off, SecureStore fail-closed (no plaintext fallback), OTA https-only + SHA-256 mandatory, Gemini keys x-goog-api-key header me, Diag/crash logs me secret redaction
- 2.68: Ultron mode — crimson Ultron orb (3D WebGL + native fallback), Ultron theme + red orb palette + logo badge, 'Nova Ultron ko bulao' / 'Ultron mode' summon (voice + local command) and 'Ultron ko band karo'/'wapas Nova' dismiss, Ultron Pilot tool (start/stop/status/read/tap/type/swipe/global with STOP overlay + notification, 5-min quiet auto-stop, screen-off stop, banking/payment/password apps blocked, password/PIN/OTP fields never typed, risky send/pay/delete/install taps need confirmation)
- 2.69: Ultron 3D orb — dedicated Three.js crimson core WebView (ultron3d.html, pulse/tilt/state/mic-reactive, low-RAM aware, native fallback on failure) + Ultron voice changed to Orus + live session voice switch with resumption handle when persona/voice changes
- 2.70: Ultron orb task animations — 11 task categories (core/scan/execute/search/memory/network/device/voice/security/swarm/evolve), live label pill, distinct 3D FX per category (scanner rings, orb spin, data nodes, uplink lines, swarm satellites, evolve wireframe), hooked into ToolRunner tool calls, AgentEngine runs, UltronPilot actions and voice states
- 2.72: Fix Gemini Live 1007 (pilot steps ARRAY items schema + defensive ARRAY items) + Ultron Overdrive — power-only Ultron toolset (Nova routine tools disabled in declarations + ToolRunner gate), `mission` tool/engine (background autonomous missions, 120 steps / 30 min, checkpoint resume, tactical notes, persistent list), Overdrive planning/agent prompts, Ultron-specific tool guide, panic/persona-off pauses missions
- 2.71: Ultron Pilot 2.0 + Vision Pilot — Ask/Auto/Observe policy modes, per-app allowlist with wildcard, 200-entry on-device audit log, plan/run (max 20 steps, continue_on_error, verify), new actions (long_press, drag, key, scroll_find, wait, launch, deep_link, clipboard_get/set, screenshot/screen_off), Gemini screen grounding (vision_read, vision_tap with VisionCore coordinate parsing), masked typed/clipboard text in audit, and instant panic stop ("Ultron stop/ruko")
- 2.73: Ultron Wake Word + HUD 2.0 — "Ultron jago"/"Ultron" local wake phrase (Vosk, Hinglish + Devanagari variants, works with any custom wake word, trailing command becomes session query, auto-switches to Ultron persona + live voice loop; "Nova"/custom wake still works as before) + Ultron HUD overlay from the ULTRON badge (Overdrive mission timeline with live steps/progress bar/plan/notes, PAUSE/RESUME/ABORT controls, auto-refresh while a mission is running, and Ultron-tagged chat history with FULL HISTORY link; global History page marks ULTRON turns)
- 2.74: OpenCode Live Home Panel — HomePage par live OPENCODE LIVE card (status, live code/diff, commands, error + fix detection, step/tool/token meta, elapsed, final answer/error; tap to expand, ✕ to dismiss) + TermuxTool python3 live log poller + `--` task arg fix
- 2.75: OpenCode free models in Settings — Settings → Agent & Termux → OpenCode model me saare 10 free models (deepseek-v4.1-flash-free default, flint-v1.1-free, hy4-flash-free, iceman-free, mimo-v2.6-flash-free, muse-ember-1.1-free, nemotron-3.5-lightning-free, nemotron-3.5-super-vl-free, crux-alpha-free, big-pickle) selectable chips (tap = instant save) + custom model field; OpenCode Live poll 2.2s → 1.2s
- 2.76: OpenCode auto-fallback + fail-fast — free usage limit aate hi stuck process turant kill hoke next free model try hota hai (ordered fallback list, custom model bhi first), saare models limit ho to real error foran dikhta hai; Live card me fallback/error event + status, `--print-logs --log-level ERROR` se quota error detect
- 2.77: Settings global search — Settings ke top par search bar (clear button + result count + empty state); saari categories aur ~120 settings items + legacy full settings searchable, Hinglish keywords (paisa, paani, dawai, ghar, kapde) ke saath; token match sabhi words par, exact title top par; section result tap → category, item result tap → sahi category me focus scroll + 2.2s highlight, legacy result → full settings dialog; layout/positions unchanged
- 2.78: Wake word fix + corner orb — local Vosk model en-IN → en-US (hey/nova/ultra vocab, legacy model cleanup), "hey nova"/"hey ultron" matching (ultra + hey/jago/mode/on context, ultra+tron pair), softer speech threshold (0.007) + longer hold (1100ms) in battery saver; corner overlay orb (top-end, TYPE_APPLICATION_OVERLAY) breathing idle + violet (Nova) / crimson (Ultron) flash on wake, Settings → Voice & Wake toggle "Corner orb indicator" + overlay permission
- 2.79: Edge RGB light — corner orb ki jagah poori display ke charo side RGB edge light: Nova app open hote hi charo taraf RGB breathing border (WakeEdgeView, root ke top par, touch transparent), "Hey Nova" bolne par violet aur "Hey Ultron" bolne par crimson flash (2.4s, phir wapas in-app RGB), background me wake par full-screen overlay (TYPE_APPLICATION_OVERLAY, fitInsetsTypes=0 + cutout short edges) sirf flash duration ke liye dikhta hai aur baaki time hidden; Settings → Voice & Wake toggle "Edge RGB light"
- 2.80: Wake word accuracy fix — Vosk model en-US "hey nova"/"ultra" ko galat sunta tha (e.g. "he nor were", "hey i'll drawn"); ab Recognizer grammar-restricted hai (WakeGrammarCore: nova/ultra wake phrases + common Hinglish/English command words + `[unk]`), `[unk]` tokens strip, solo "ultra"/"hey ultra" aur grammar output match; trailing command ke common words query me preserve hote hain; fallback unconstrained agar grammar load fail ho
- 2.81: Nova wake diagnostics + phonetic variants — Health / Problems me WAKE DEBUG (grammar on/off, saved wake word), WAKE PARTIAL (last partial), WAKE HEARD (last 8 endpoint transcripts), WAKE HITS; grammar me "no va"/"hey no va"/"no vah"/"nowa"/"novah"/"novha"/"nobha"/"nauva" variants + matcher me nobha; taaki Indian pronunciation "Nova" bhi pakda jaye
- 2.82: Nova wake hamesha available — custom wake word set hone par bhi "Hey Nova"/"Nova" + "Hey Ultron" dono kaam karte hain; grammar me Nova/Ultron phrases always included, matcher custom target check ke baad Nova fallback, ultron-configured target par Nova wake ko Ultron nahi samjha jata
- 2.83: Background headless voice session + wake false-trigger fix — "Hey Nova"/"Hey Ultron" ab app screen khole bina background me voice session start karte hain (NovaWakeService ke andar HeadlessVoiceSession; notification "Nova sun rahi hai"/"Nova bol rahi hai" + "Band karo"; idle auto-stop; CONFIRM tools background me deny), aur solo wake ab Vosk endpoint + minimum mic energy ke baad hi fire hota hai (transient partials se false activation band)
- 2.84: Owner-only wake + media guard + heavy-task handoff — wake aur live voice dono owner voiceprint par (doosri awaaz/media par block, owner audio buffer flush), Settings toggles, WakeTrace rejects diagnostics; heavy task chat se auto-detect hoke Ultron Overdrive ko delegate (HeavyTaskCore, 120 steps/30 min, delegated prompt + Nova/Ultron dono tools, result notification)
- 2.85: Notifications & Calls pack — incoming notification read-aloud local TTS (Settings → Auto-Reply card me toggles + TTS test, locked-screen-only mode, app/sender/text format, dedupe, Devanagari par hi-IN voice), caller announce ("Incoming call from <naam>"), call ringing par voice "pick up/uthao/answer" ya "reject/kaat do/decline" se call answer/reject (CallRingState, CallCommandCore, CallAnswerer → TelecomManager + accessibility tap fallback, ANSWER_PHONE_CALLS runtime permission, wake grammar me call phrases)
- 2.86: WhatsApp pack — `whatsapp_read` (open chat screen text via accessibility ya recent notifications snapshot/history, TTS local speak), `send_whatsapp_file` (latest gallery photo ya path/content URI se attachment, NovaShareProvider + share sheet, accessibility se contact select + Send auto-tap, 100MB cap), `whatsapp_call` (voice/video call button auto-tap from chat, fallback manual instruction), WhatsApp Business w4b support (`business=true`), 3 new tools registered async + ToolPolicy/VoiceGuardian/ToolSelector/Prefs guide
- 2.87: Live Vision pack — `live_screen` tool (live voice session only): LiveScreenActivity MediaProjection consent + LiveScreenService foreground (`mediaProjection`, Stop action notification) low-FPS screen frames (720px wide, JPEG ~55 quality, 1s QA / 0.7s game) Gemini Live ko `sendVideoFrame` se stream; `mode=qa` screen Q&A prompt, `mode=game` Hinglish game commentary prompt; LiveScreenCore battery guard (<=20% charging off: FPS slow + duration 30s cap, <=10%: 15s, <=5%: block) + resolution scaling; session end par auto-stop; live_screen tool registered + ToolSelector/Prefs guide
- 2.88: Whiteboard teaching pack — `whiteboard` tool + WhiteboardActivity full-screen animated board (1000x1400 normalized layout, step title/bullets/equation, diagrams from hints: `flow: A -> B -> C`, `box:`, `circle:`, `arrow:`, `line:`); WhiteboardCore parser/layout/wrap/flashcards + tests; step-by-step reveal animation + local TTS narration (`narrate=true`), live calls me `narrate=false`; Prev/Replay/Next/Cards/Close controls; `save_cards=true` ya Cards button se StudyTool.addWhiteboardCards step flashcards study deck me add (study routing); tool registered async + ToolSelector/Prefs guide
- 2.89: Document studio pack — `document_studio` tool (async): docx/xlsx/pptx pure-Kotlin OOXML zip builders (docx paragraphs/headings/bullets, xlsx multi-sheet inline strings + numeric cells + CSV/TSV input, pptx slides master/layout/theme + title/bullets), Hindi-safe PDF via PdfDocument + StaticLayout (Devanagari rendering, page numbers, page-break guard), resume/CV builder (fields -> PDF/DOCX/both); DocumentStudioCore (parsers/sanitizers/zip) + DocumentStudioTool (Downloads/Nova MediaStore save + NovaShareProvider content URI); DocumentStudioCoreTest + ToolSelector/Prefs routing ("word file", "excel", "ppt", "resume", "hindi pdf" etc.)

## Phase 0 — Base mazboot (abhi)
- [x] Nova 2.59 install + verify; purane APK delete (sirf latest APK rakha, ~400MB free)
- [x] Nova defaults: agent steps 50, time budget 600s, DeepSeek sub-agent ON (agar key hai)
- [x] Backup/export: prefs, memory, yaadein; restore test
- [x] Crash/battery/startup audit (Diagnostics screen, logcat) — 2.57 se daily Device Health check; 2.62 me startup/battery/thermal/crash diagnostics add
- [x] GitHub repo + Actions cloud build (optional): APK cloud me bane, phone par sirf download/install

## Phase 1 — Voice & Guardian (top priority)
- [x] Voice Guardian: real-device tuning (owner 3-5 samples, Hindi/English, media/video filter, lock reliability)
- [x] Away Mode: warning -> lock flow, 3 strikes/20s, cancel on owner voice — test on device
- [x] Wake word: accuracy + battery (Vosk), custom wake word tuning — 2.62 variants; 2.64 battery saver toggle (silence-gated Vosk + idle reset)
- [x] Live voice: barge-in, background noise, Hinglish STT/TTS quality, response latency — 2.63 Noise Guard + mic gate + Hinglish style; 2.64 adaptive low-latency prebuffer

## Phase 2 — Intelligence (Pro level)
- [x] LlmRouter upgrade: Gemini (live/vision) + DeepSeek/OpenCode (agent) + fallback free models; usage/cost guard
- [x] Agent reliability: plan/verify, tool retries, long-task checkpoint + resume (step/time limit ke baad)
- [x] Memory: facts + preferences + episodes + summaries (Yaadein/MemoryStore), auto recall, export/import
- [x] Proactive engine: useful routines/reminders/notifications, no spam

## Phase 3 — 3D Nova presence
- [x] Current character ka 3D look: rigged stylized 3D humanoid ya 2.5D layered puppet (depth/parallax) — rigged RPM 3D model + looks wired (2.65)
- [x] Blink, lip-sync, hand wave, moods, outfits, persona looks (Nova / Pro / Rogue) — 3D stage + 2.65 outfit/hair/eye looks
- [x] HomePage performance on phone (WebView/Three.js memory) — 2.65 render pause hidden/scroll/overlay + low-RAM WebGL profile

## Phase 4 — Super agent / automation
- [x] Device automation via Accessibility/Termux; WhatsApp/SMS/call auto-reply reliability — call auto-reply 2.66
- [ ] Smart home, health, expenses, PC control polish
- [ ] Custom tools/MCP, SubAgent/Swarm quality; risky actions par confirmation
- [ ] Screen vision/camera actions

## Phase 5 — Polish & release
- [x] UX: themes (Clay/Glass), onboarding, permission wizard, Hinglish copy consistency
- [x] Security/privacy audit (keys, logs) — 2.67
- [x] Unit tests + on-device smoke checklist; har release 2.37+ OTA

## Maya gap features plan (Android-only, phone-only)

- [x] 2.85 — Notifications & Calls pack: local TTS + incoming notification/message auto read-aloud (locked-screen-only mode, dedupe, Hindi/English voice); caller name announce + "pick up/reject/uthao/kaat do" voice se call answer/reject (TelecomManager + accessibility fallback). Quiet hours / per-app filter next iteration me.
- [x] 2.86 — WhatsApp pack: chats read aloud (accessibility/notification parse via `whatsapp_read`), photos/files send (`send_whatsapp_file`), WhatsApp voice/video call trigger (`whatsapp_call`), WhatsApp Business support
- [x] 2.87 — Live Vision pack: live screen share Q&A (`live_screen mode=qa`, MediaProjection low-FPS frames -> Gemini Live, battery guard); live game commentary (`mode=game`)
- [x] 2.88 — Whiteboard teaching: full-screen animated whiteboard (`whiteboard` tool, WhiteboardActivity, TTS narration, save_cards study flashcards)
- [x] 2.89 — Document studio: Word/Excel/PowerPoint/resume creation + Hindi PDF (pure-Kotlin OOXML + PdfDocument, Downloads/Nova + shareable URI)
- [ ] 2.90 — Social + deploy + watchlist: Instagram/Facebook post (share-intent prefill, accessibility auto-post optional); Vercel deploy via Termux/REST (Ultron dev tool); stock/crypto watchlist + alerts
- [ ] 2.91 — Live wallpaper characters: WallpaperService 3D/2D avatar, low-RAM fallback, character picker
- Note: heavy tasks (coding/deploy/live vision in Ultron) Nova se Ultron Overdrive ko delegate; builds/tests GitHub Actions par (phone par gradle build nahi).

## Phone-only tips
- Heavy build se pehle background apps band + phone restart
- Bhaari AI/3D cloud par (HF Spaces / Colab / GitHub Actions), result phone par
- Storage: latest APK ke alawa purane APK delete; cache clean
