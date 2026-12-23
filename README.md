# PocketOps — Mobile MCP & Personal Ops Agent

An Android-native **Agentic AI** and **Model Context Protocol (MCP)** client built with **Kotlin**, **Jetpack Compose**, and a framework-free **multi-module architecture**.

Unlike basic chat wrappers, PocketOps implements a full **Plan → Tool Call → Policy Check → Human-in-the-Loop Approval → Execute → Audit** loop across local device tools and dynamically discovered remote MCP servers.

---

## Key Engineering Highlights

- **Real MCP Client (`:core:mcp`)**: JSON-RPC 2.0 Streamable HTTP client supporting `initialize`, `tools/list`, and `tools/call` with Bearer token auth and automatic tool registration into the unified `ToolRegistry`.
- **Policy Engine & Human-in-the-Loop (HITL) Guardrails (`:core:agent`)**:
  - Every tool has a risk tier (`READ`, `WRITE`, `DESTRUCTIVE`) and runtime policy (`Auto`, `Always Ask`, `Disabled`).
  - Mutating actions suspend the orchestrator on a `CompletableDeferred<ApprovalDecision>` and render a native Compose **Approval Card** (`Approve` / `Reject`).
  - Enforces `maxSteps`, identical-call loop detection, and per-tool timeouts independently of the LLM.
- **Visible Execution Trace & Audit Trail**: Collapsible live step timeline showing tool name, risk level, latency (`ms`), arguments, and output, backed by a full Audit Log tab.
- **Zero-Key Demo Mode + Pluggable Live LLM (`:core:llm`)**: Works out-of-the-box offline with `DemoLlmClient` so reviewers can test multi-step planning and HITL approvals immediately, or switch to live **Gemini** with an API key in the **Tool Hub** tab.
- **Automated Agent Evals (`:evals`)**: Deterministic evaluation suite verifying read-before-write planning, HITL enforcement, prompt-injection policy blocking, and runaway loop termination.

---

## Architecture

```mermaid
flowchart TD
    UI["Compose UI (:feature:mission & :feature:hub)"] --> Orchestrator["AgentOrchestrator (:core:agent)"]
    Orchestrator --> LLM["LlmClient (:core:llm) — Demo / Gemini"]
    Orchestrator --> Policy["PolicyEngine & Guardrails"]
    Orchestrator --> Registry["ToolRegistry"]
    Orchestrator --> Audit["AuditLogRepository"]
    Registry --> Device["Local Device Tools (:tools:device)"]
    Registry --> McpAdapter["McpToolAdapter (:core:mcp)"]
    McpAdapter --> Remote["Remote MCP Servers (JSON-RPC 2.0)"]
```

### Module Structure

| Module | Type | Responsibility |
| :--- | :--- | :--- |
| `:core:model` | Pure Kotlin JVM | Domain models (`AgentTool`, `ToolCall`, `TraceStep`, `ApprovalRequest`, `AuditEntry`) |
| `:core:llm` | Pure Kotlin JVM | Provider-agnostic `LlmClient`, `GeminiLlmClient` (Ktor), `DemoLlmClient` |
| `:core:mcp` | Pure Kotlin JVM | JSON-RPC 2.0 MCP Client + `McpToolAdapter` + Ktor `MockEngine` tests |
| `:core:agent` | Pure Kotlin JVM | `AgentOrchestrator`, `PolicyEngine`, `ToolRegistry`, `McpServerManager`, `AgentGuardrails` |
| `:tools:device` | Android Library | Built-in Calendar, Notes, Reminders, and Demo GitHub tools |
| `:feature:mission` | Android Compose | Mission chat feed, live collapsible Execution Trace, HITL Approval Cards |
| `:feature:hub` | Android Compose | Tool Permission Policies, Remote MCP Server connector, LLM Mode toggle, Audit Log |
| `:evals` | Pure Kotlin JVM | Automated safety, policy, and multi-step planning eval suite |
| `:app` | Android App | Material 3 theme, Navigation, `AppContainer` DI wiring |

---

## Quick Start

1. Open `pocket-ops` in **Android Studio** or run from terminal:
   ```bash
   ./gradlew :core:mcp:test :evals:test :app:assembleDebug
   ```
2. Install the debug APK on an emulator or device.
3. Tap **"Plan my day around open GitHub issues and save a prep note"** to experience the full multi-step execution trace and Human-in-the-Loop approval flow in **Demo Mode** (no API key needed).
4. Open the **Tool Hub** tab to:
   - Toggle tool permissions (`Auto`, `Always Ask`, `Disabled`)
   - Connect a real Streamable HTTP MCP server
   - Enable live **Gemini** mode with your API key
   - Inspect the tool **Audit Log**

---

## Roadmap

- [ ] Persist Notes, Chat Sessions, and Audit Logs with **Room**
- [ ] Connect `DeviceCalendarTools` to Android `CalendarContract` with runtime permission flow
- [ ] Add `WorkManager` proactive Morning Briefing agent worker
- [ ] Support editable arguments directly inside the HITL Approval Card
- [ ] Add Compose UI screenshot & interaction tests
