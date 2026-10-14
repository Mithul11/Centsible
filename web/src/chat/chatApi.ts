import { apiStream } from '../api/client';
import type { ChatRequest } from '../api/types';
import { readSse } from '../lib/sse';
import { toChatEvent, type ChatEvent } from './chatModel';

/**
 * POST /api/chat and yield its Server-Sent Events. fetch + ReadableStream is used because EventSource can neither
 * POST nor send the Authorization header. Errors before the stream starts (400, 401, 403, 429, 503) are thrown as
 * ApiError by apiStream; unknown events are skipped.
 */
export async function* streamChat(request: ChatRequest, signal: AbortSignal): AsyncGenerator<ChatEvent> {
  const res = await apiStream('/api/chat', {
    method: 'POST',
    body: request,
    signal,
    accept: 'text/event-stream, application/problem+json, application/json',
  });
  if (!res.body) return;
  for await (const raw of readSse(res.body)) {
    const event = toChatEvent(raw);
    if (event) yield event;
  }
}
