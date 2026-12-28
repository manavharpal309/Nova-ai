# Nova ProMax Roadmap (Phone-only)

Goal: Nova ko reliable personal AI companion + phone agent banane ke liye step-by-step ProMax.
Constraint: sirf phone (3.7GB RAM, 8 core, ~7.3GB free storage, no PC, no root).
Rule: har release me 1-2 features, unit tests pass, `./build-apk.sh`, device par install + test, phir OTA sync.

## Phase 0 — Base mazboot (abhi)
- [ ] Nova 2.36 install + verify; purane APK delete (~750MB free)
- [ ] Nova defaults: agent steps 50, time budget 600s, DeepSeek sub-agent ON (agar key hai)
- [ ] Backup/export: prefs, memory, yaadein; restore test
- [ ] Crash/battery/startup audit (Diagnostics screen, logcat)
- [ ] GitHub repo + Actions cloud build (optional): APK cloud me bane, phone par sirf download/install

## Phase 1 — Voice & Guardian (top priority)
- [ ] Voice Guardian: real-device tuning (owner 3-5 samples, Hindi/English, media/video filter, lock reliability)
- [ ] Away Mode: warning -> lock flow, 3 strikes/20s, cancel on owner voice — test on device
- [ ] Wake word: accuracy + battery (Vosk), custom wake word tuning
- [ ] Live voice: barge-in, background noise, Hinglish STT/TTS quality, response latency

## Phase 2 — Intelligence (Pro level)
- [ ] LlmRouter upgrade: Gemini (live/vision) + DeepSeek/OpenCode (agent) + fallback free models; usage/cost guard
- [ ] Agent reliability: plan/verify, tool retries, long-task checkpoint + resume (step/time limit ke baad)
- [ ] Memory: facts + preferences + episodes + summaries (Yaadein/MemoryStore), auto recall, export/import
- [ ] Proactive engine: useful routines/reminders/notifications, no spam

## Phase 3 — 3D Nova presence
- [ ] Current character ka 3D look: rigged stylized 3D humanoid ya 2.5D layered puppet (depth/parallax)
- [ ] Blink, lip-sync, hand wave, moods, outfits, persona looks (Nova / Pro / Rogue)
- [ ] HomePage performance on phone (WebView/Three.js memory)

## Phase 4 — Super agent / automation
- [ ] Device automation via Accessibility/Termux; WhatsApp/SMS/call auto-reply reliability
- [ ] Smart home, health, expenses, PC control polish
- [ ] Custom tools/MCP, SubAgent/Swarm quality; risky actions par confirmation
- [ ] Screen vision/camera actions

## Phase 5 — Polish & release
- [ ] UX: themes (Clay/Glass), onboarding, permission wizard, Hinglish copy consistency
- [ ] Security/privacy audit (keys, logs)
- [ ] Unit tests + on-device smoke checklist; har release 2.37+ OTA

## Phone-only tips
- Heavy build se pehle background apps band + phone restart
- Bhaari AI/3D cloud par (HF Spaces / Colab / GitHub Actions), result phone par
- Storage: latest APK ke alawa purane APK delete; cache clean
