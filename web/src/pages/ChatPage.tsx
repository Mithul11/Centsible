import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { Link } from 'react-router';
import { queryKeys } from '../api/endpoints';
import { CHAT_MAX_MESSAGE_CHARS } from '../api/types';
import { streamChat } from '../chat/chatApi';
import {
  agentLabel,
  applyChatEvent,
  buildHistory,
  mentionsProposal,
  outcomeNotice,
  progressLabel,
  type AssistantMessage,
  type ChatMessage,
} from '../chat/chatModel';
import { ProblemAlert } from '../components/ProblemAlert';
import { ApiError } from '../lib/problem';

const EXAMPLES = [
  'How much is left in my groceries budget this month?',
  'Am I on track for minimum balance in my savings account?',
  'Plan a ₹25,000 expense for Diwali shopping on 1 November.',
];

/** Pre-stream errors in the words the user needs. */
function chatError(error: unknown): unknown {
  if (!(error instanceof ApiError)) return error;
  if (error.status === 503) {
    return new ApiError({
      status: 503,
      title: "Chat isn't configured",
      detail: 'This Centsible server has no AI provider set up, so the assistant is unavailable. Everything else still works.',
    });
  }
  if (error.status === 429) {
    return new ApiError({
      status: 429,
      title: 'Too many messages',
      detail: "You've sent a lot of messages in a short time. Please wait before sending another.",
      retryAfterSeconds: error.retryAfterSeconds,
    });
  }
  if (error.status === 403) {
    return new ApiError({
      status: 403,
      title: 'The assistant is not available with this access',
      detail: 'Chat needs at least one of the scopes txn:read, txn:write, budget:read, loan:read or plan:write.',
    });
  }
  return error;
}

const NOTICE_CLASS = { info: 'alert-info', warn: 'alert-warn', error: 'alert-error' } as const;

function AssistantBubble({ message }: { message: AssistantMessage }) {
  const notice = message.state === 'done' ? outcomeNotice(message.outcome) : null;
  return (
    <li className="chat-message chat-assistant">
      <p className="chat-author">
        Centsible assistant
        {message.agent && <span className="badge badge-tone-neutral badge-gap">{agentLabel(message.agent)}</span>}
      </p>
      {message.state === 'streaming' && (
        <p className="muted small chat-progress" aria-hidden="true">
          {progressLabel(message)}
        </p>
      )}
      {/* Plain text only: the reply is never interpreted as HTML or markdown. */}
      {message.text && <p className="chat-text">{message.text}</p>}
      {notice && (
        <div className={`alert ${NOTICE_CLASS[notice.tone]}`}>
          <p className="alert-title">{notice.title}</p>
          <p>{notice.detail}</p>
        </div>
      )}
      {message.state === 'error' && <p className="alert alert-error">{message.errorMessage ?? 'The assistant could not answer.'}</p>}
      {message.state === 'stopped' && <p className="muted small">Stopped.</p>}
      {mentionsProposal(message) && (
        <p className="alert alert-info">
          Nothing has changed yet. <Link to="/proposals">Review the proposal</Link> to approve, edit or reject it.
        </p>
      )}
      {message.state === 'done' && message.tools.length > 0 && (
        <p className="muted small">
          Looked up with: {message.tools.map((t, i) => (
            <span key={t}>
              {i > 0 && ', '}
              <code>{t}</code>
            </span>
          ))}
        </p>
      )}
    </li>
  );
}

let messageSeq = 0;
const nextId = () => `m${++messageSeq}`;

export function ChatPage() {
  const queryClient = useQueryClient();
  const inputId = useId();
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [input, setInput] = useState('');
  const [inputError, setInputError] = useState<string | null>(null);
  const [requestError, setRequestError] = useState<unknown>(null);
  const [cooldown, setCooldown] = useState(false);
  const [busy, setBusy] = useState(false);
  const controller = useRef<AbortController | null>(null);
  const endRef = useRef<HTMLDivElement>(null);

  // Abort an in-flight reply when leaving the page.
  useEffect(() => () => controller.current?.abort(), []);

  useEffect(() => {
    endRef.current?.scrollIntoView?.({ block: 'nearest' });
  }, [messages]);

  const streamingMessage = messages.find((m): m is AssistantMessage => m.role === 'assistant' && m.state === 'streaming');

  function update(id: string, fn: (m: AssistantMessage) => AssistantMessage) {
    setMessages((list) => list.map((m) => (m.id === id && m.role === 'assistant' ? fn(m) : m)));
  }

  async function send(text: string) {
    const history = buildHistory(messages);
    const assistantId = nextId();
    setMessages((list) => [
      ...list,
      { id: nextId(), role: 'user', text },
      { id: assistantId, role: 'assistant', text: '', state: 'streaming', stage: null, agent: null, tools: [], outcome: null, errorMessage: null },
    ]);
    setRequestError(null);
    setBusy(true);
    const abort = new AbortController();
    controller.current = abort;
    try {
      for await (const event of streamChat({ message: text, history }, abort.signal)) {
        update(assistantId, (m) => applyChatEvent(m, event));
        if (event.type === 'done' && event.toolCalls.some((t) => t.startsWith('propose'))) {
          void queryClient.invalidateQueries({ queryKey: queryKeys.proposals });
        }
      }
      update(assistantId, (m) =>
        m.state === 'streaming' ? { ...m, state: 'error', text: '', errorMessage: 'The connection closed before the reply finished. Please try again.' } : m,
      );
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') {
        update(assistantId, (m) => (m.state === 'streaming' ? { ...m, state: 'stopped' } : m));
      } else {
        const problem = chatError(e);
        setRequestError(problem);
        update(assistantId, (m) => ({ ...m, state: 'error', text: '', errorMessage: 'The message was not answered. See the details below.' }));
        if (problem instanceof ApiError && problem.status === 429) {
          setCooldown(true);
          window.setTimeout(() => setCooldown(false), (problem.retryAfterSeconds ?? 30) * 1000);
        }
      }
    } finally {
      if (controller.current === abort) controller.current = null;
      setBusy(false);
    }
  }

  function onSubmit(event?: FormEvent) {
    event?.preventDefault();
    const text = input.trim();
    if (!text) {
      setInputError('Type a question first.');
      return;
    }
    if (text.length > CHAT_MAX_MESSAGE_CHARS) {
      setInputError(`Keep messages under ${CHAT_MAX_MESSAGE_CHARS} characters.`);
      return;
    }
    if (busy || cooldown) return;
    setInputError(null);
    setInput('');
    void send(text);
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      onSubmit();
    }
  }

  return (
    <section aria-labelledby="chat-title" className="chat-page">
      <div className="page-header">
        <h1 id="chat-title">Chat</h1>
        {messages.length > 0 && (
          <button type="button" className="btn" onClick={() => setMessages([])} disabled={busy}>
            Clear conversation
          </button>
        )}
      </div>
      <p className="muted">
        Ask about your spending, budgets, loans and minimum balance, or ask for a plan. Every number comes from Centsible&apos;s own
        calculations, and anything the assistant suggests changing waits for your approval. It never moves money. The conversation is
        not saved and is lost when you leave this page.
      </p>

      {messages.length === 0 && (
        <div className="card">
          <p>Try asking:</p>
          <ul className="plain-list stack-tight">
            {EXAMPLES.map((ex) => (
              <li key={ex}>
                <button type="button" className="btn-link" onClick={() => setInput(ex)}>
                  {ex}
                </button>
              </li>
            ))}
          </ul>
        </div>
      )}

      {/* aria-busy holds back announcements until the whole reply has arrived. */}
      <ol className="chat-log plain-list" role="log" aria-label="Conversation" aria-busy={busy}>
        {messages.map((m) =>
          m.role === 'user' ? (
            <li key={m.id} className="chat-message chat-user">
              <p className="chat-author">You</p>
              <p className="chat-text">{m.text}</p>
            </li>
          ) : (
            <AssistantBubble key={m.id} message={m} />
          ),
        )}
      </ol>
      <div ref={endRef} />
      <p role="status" className="visually-hidden">
        {streamingMessage ? progressLabel(streamingMessage) : ''}
      </p>

      <ProblemAlert error={requestError} />

      <form className="card chat-composer" onSubmit={onSubmit} noValidate aria-label="Send a message">
        <div className="field">
          <label htmlFor={inputId}>Message</label>
          <textarea
            id={inputId}
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={onKeyDown}
            rows={3}
            maxLength={CHAT_MAX_MESSAGE_CHARS}
            aria-invalid={inputError ? true : undefined}
            aria-describedby={`${inputId}-hint${inputError ? ` ${inputId}-error` : ''}`}
          />
          <p id={`${inputId}-hint`} className="field-hint">
            Enter to send, Shift+Enter for a new line. {input.length}/{CHAT_MAX_MESSAGE_CHARS} characters. Don&apos;t include card or
            account numbers; they are masked anyway.
          </p>
          {inputError && (
            <p id={`${inputId}-error`} className="field-error">
              {inputError}
            </p>
          )}
        </div>
        <div className="button-row">
          {busy ? (
            <button type="button" className="btn" onClick={() => controller.current?.abort()}>
              Stop
            </button>
          ) : (
            <button type="submit" className="btn btn-primary" disabled={cooldown}>
              {cooldown ? 'Please wait…' : 'Send'}
            </button>
          )}
        </div>
      </form>
    </section>
  );
}
