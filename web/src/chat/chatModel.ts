/**
 * Pure chat logic: typed SSE events from POST /api/chat, the conversation reducer and the history sent back to
 * the API. The reply text is only ever rendered as plain text.
 */
import { CHAT_MAX_HISTORY_TURNS, CHAT_MAX_MESSAGE_CHARS, type ChatHistoryTurn } from '../api/types';
import type { SseEvent } from '../lib/sse';

export type ChatEvent =
  | { type: 'status'; stage: string }
  | { type: 'route'; agent: string; classifiedByModel: boolean }
  | { type: 'tool'; name: string }
  | { type: 'delta'; text: string }
  | { type: 'done'; status: string; agent: string | null; toolCalls: string[] }
  | { type: 'error'; message: string };

function parseObject(data: string): Record<string, unknown> | null {
  try {
    const value: unknown = JSON.parse(data);
    return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

const str = (v: unknown): string | null => (typeof v === 'string' ? v : null);

/** Maps a raw SSE event to a chat event. Unknown event names and malformed payloads return null and are ignored. */
export function toChatEvent(event: SseEvent): ChatEvent | null {
  const body = parseObject(event.data);
  if (!body) return null;
  switch (event.event) {
    case 'status': {
      const stage = str(body['stage']);
      return stage === null ? null : { type: 'status', stage };
    }
    case 'route': {
      const agent = str(body['agent']);
      return agent === null ? null : { type: 'route', agent, classifiedByModel: body['classifiedByModel'] === true };
    }
    case 'tool': {
      const name = str(body['name']);
      return name === null ? null : { type: 'tool', name };
    }
    case 'delta': {
      const text = str(body['text']);
      return text === null ? null : { type: 'delta', text };
    }
    case 'done': {
      const status = str(body['status']);
      if (status === null) return null;
      const calls = Array.isArray(body['toolCalls']) ? body['toolCalls'].filter((c): c is string => typeof c === 'string') : [];
      return { type: 'done', status, agent: str(body['agent']), toolCalls: calls };
    }
    case 'error':
      return { type: 'error', message: str(body['message']) ?? "The assistant couldn't answer right now. Please try again." };
    default:
      return null;
  }
}

// ---------------------------------------------------------------- conversation

export type AssistantState = 'streaming' | 'done' | 'error' | 'stopped';

export interface UserMessage {
  id: string;
  role: 'user';
  text: string;
}

export interface AssistantMessage {
  id: string;
  role: 'assistant';
  text: string;
  state: AssistantState;
  /** Latest stage from `status` events. */
  stage: string | null;
  agent: string | null;
  tools: string[];
  /** `done.status`: OK, FAILED_VERIFICATION, NOT_PERMITTED, BLOCKED, UNAVAILABLE, or something newer. */
  outcome: string | null;
  errorMessage: string | null;
}

export type ChatMessage = UserMessage | AssistantMessage;

/** Applies one streamed event to the assistant message it belongs to. */
export function applyChatEvent(message: AssistantMessage, event: ChatEvent): AssistantMessage {
  if (message.state !== 'streaming') return message;
  switch (event.type) {
    case 'status':
      return { ...message, stage: event.stage };
    case 'route':
      return { ...message, agent: event.agent };
    case 'tool':
      return message.tools.includes(event.name) ? message : { ...message, tools: [...message.tools, event.name] };
    case 'delta':
      return { ...message, text: message.text + event.text };
    case 'done':
      return {
        ...message,
        state: 'done',
        outcome: event.status,
        agent: event.agent ?? message.agent,
        tools: event.toolCalls.length > 0 ? event.toolCalls : message.tools,
      };
    case 'error':
      // The server sends no partial reply on error; drop anything received so far.
      return { ...message, state: 'error', text: '', errorMessage: event.message };
  }
}

/** Progress text for a streaming reply. */
export function progressLabel(message: AssistantMessage): string {
  const lastTool = message.tools[message.tools.length - 1];
  if (message.stage === 'verified') return 'Checked against your data. Writing…';
  if (lastTool) return `Using ${lastTool}…`;
  if (message.agent) return `Asking the ${agentLabel(message.agent)}…`;
  if (message.stage === 'routing' || message.stage === null) return 'Routing…';
  if (message.stage === 'verifying') return 'Checking numbers…';
  return `${message.stage}…`;
}

const AGENTS: Record<string, string> = {
  categorizer: 'categorizer',
  insights: 'insights agent',
  planner: 'planner',
  deals: 'deals agent',
  supervisor: 'assistant',
};

export function agentLabel(agent: string): string {
  return AGENTS[agent] ?? agent;
}

export interface OutcomeNotice {
  tone: 'info' | 'warn' | 'error';
  title: string;
  detail: string;
}

/** Explains a non-OK `done.status`. The reply text from the server is still shown as sent. */
export function outcomeNotice(outcome: string | null): OutcomeNotice | null {
  switch (outcome) {
    case null:
    case 'OK':
      return null;
    case 'FAILED_VERIFICATION':
      return {
        tone: 'warn',
        title: 'Answer withheld',
        detail:
          "The numbers in the assistant's answer didn't match what Centsible calculated from your data, so the answer was not shown. Try asking again, perhaps more specifically.",
      };
    case 'NOT_PERMITTED':
      return {
        tone: 'info',
        title: 'Not allowed with this access',
        detail:
          'The assistant needs scopes your current session or token does not have (for example txn:read, budget:read, loan:read or plan:write). Sign in to the app normally, or use a token with those scopes.',
      };
    case 'BLOCKED':
      return {
        tone: 'error',
        title: 'Reply blocked',
        detail: "A safety check stopped this reply. Nothing was changed. Rephrase the question and avoid sharing personal details such as card or account numbers.",
      };
    case 'UNAVAILABLE':
      return { tone: 'info', title: 'Not available yet', detail: 'That part of the assistant is not available on this server yet.' };
    default:
      return { tone: 'info', title: 'Finished', detail: `The assistant finished with status ${outcome}.` };
  }
}

/** True when the reply created a proposal the user should review. */
export function mentionsProposal(message: AssistantMessage): boolean {
  if (message.state !== 'done') return false;
  return message.tools.some((t) => t.startsWith('propose')) || /\bproposals?\b/i.test(message.text);
}

/**
 * The history sent with the next message: the last turns of completed, successful exchanges (oldest first), at most
 * CHAT_MAX_HISTORY_TURNS, each cut to the API's per-message limit. Failed, blocked or errored replies are left out.
 */
export function buildHistory(messages: readonly ChatMessage[]): ChatHistoryTurn[] {
  const turns: ChatHistoryTurn[] = [];
  for (let i = 0; i < messages.length; i++) {
    const m = messages[i];
    if (!m) continue;
    if (m.role === 'user') {
      const reply = messages[i + 1];
      if (reply?.role === 'assistant' && reply.state === 'done' && reply.outcome === 'OK' && reply.text.trim() !== '') {
        turns.push({ role: 'USER', content: m.text.slice(0, CHAT_MAX_MESSAGE_CHARS) });
        turns.push({ role: 'ASSISTANT', content: reply.text.slice(0, CHAT_MAX_MESSAGE_CHARS) });
      }
    }
  }
  return turns.slice(-CHAT_MAX_HISTORY_TURNS);
}
