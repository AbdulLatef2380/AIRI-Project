#!/usr/bin/env python3
"""SDK-free source contracts for the performance regression fixes.

This is deliberately a structural check; it does not claim device or Perfetto
success. Device collection remains the responsibility of the Android workflow.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
def read(rel): return (ROOT / rel).read_text()
def require(label, condition):
    if not condition:
        raise SystemExit(f"FAIL {label}")
    print(f"PASS {label}")

chat = read("app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt")
agent = read("app/src/main/java/com/airi/assistant/ui/viewmodel/AgentViewModel.kt")
model = read("app/src/main/java/com/airi/assistant/ui/viewmodel/ModelController.kt")
reminder = read("app/src/main/java/com/airi/assistant/ai/skills/impl/ReminderPlanningSkill.kt")
terminal = read("app/src/main/java/com/airi/assistant/terminal/IsolatedTerminalClient.kt")
profile = read("baselineprofile/src/main/java/com/airi/assistant/baselineprofile/AiriBaselineProfile.kt")

require("attachment generation does not inherit Main", "generationJob = viewModelScope.launch(Dispatchers.Default, start = CoroutineStart.LAZY)" in chat)
require("initial/session page reads use IO", "withContext(Dispatchers.IO) { runCatching" in chat and "loadSessionPage(sessionId, CHAT_HISTORY_PAGE_SIZE, requestedOffset)\n            } }.onSuccess" in chat)
require("refresh sessions uses IO", "val sessions = withContext(Dispatchers.IO) { memoryManager.getAllSessions() }" in chat)
require("chat import persistence uses IO", "val (added, newUiMessages) = withContext(Dispatchers.IO)" in chat)
require("AgentRunStore deletion uses IO", "launch(Dispatchers.IO) { runCatching { AgentRunStore.clearIfReady() }" in agent and "launch(Dispatchers.IO) { runCatching { AgentRunStore.deleteIfReady" in agent)
require("model native load is off Main", "withContext(Dispatchers.IO) {\n                ModelManager.load" in model)
require("reminder parsing is not wrapped in Main", "execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.Main)" not in reminder)
require("terminal probe/execute are not wrapped in Main", "probe(): OsSandboxCapability = withContext(Dispatchers.Main)" not in terminal and "withContext(Dispatchers.Main) {\n            val requestId" not in terminal)
require(
    "terminal binding remains Main-safe",
    # bindService/unbindService are explicitly posted to Android's main
    # looper. IPC work itself remains on IO/Default; requiring a literal
    # Dispatchers.Main.immediate expression would reject this equivalent,
    # lifecycle-safe Handler implementation.
    "Handler(Looper.getMainLooper())" in terminal
    and "mainHandler.post(bindRunnable)" in terminal
    and "mainHandler.post {" in terminal,
)
require("baseline covers send and scroll", "pressKeyCode(66)" in profile and "device.swipe" in profile)
print("summary: performance dispatcher contracts passed")
