import { describe, expect, it } from 'vitest';
import { readSse, SseParser, type SseEvent } from './sse';

function parseAll(chunks: string[]): SseEvent[] {
  const parser = new SseParser();
  const events = chunks.flatMap((c) => parser.push(c));
  return [...events, ...parser.end()];
}

describe('SseParser', () => {
  it('parses Spring-style events without a space after the colon', () => {
    const events = parseAll(['event:status\ndata:{"stage":"routing"}\n\n']);
    expect(events).toEqual([{ event: 'status', data: '{"stage":"routing"}', id: null }]);
  });

  it('drops exactly one leading space and keeps the rest', () => {
    expect(parseAll(['data:  two spaces\n\n'])[0]?.data).toBe(' two spaces');
  });

  it('joins multi-line data with newlines', () => {
    const events = parseAll(['event: delta\ndata: first line\ndata: second line\ndata:\n\n']);
    expect(events).toHaveLength(1);
    expect(events[0]?.data).toBe('first line\nsecond line\n');
  });

  it('handles events split across chunks at any point', () => {
    const text = 'event:route\ndata:{"agent":"insights"}\n\nevent:delta\ndata:{"text":"Hi"}\n\n';
    for (let cut = 1; cut < text.length; cut++) {
      const events = parseAll([text.slice(0, cut), text.slice(cut)]);
      expect(events.map((e) => e.event)).toEqual(['route', 'delta']);
      expect(events[1]?.data).toBe('{"text":"Hi"}');
    }
  });

  it('feeds one character at a time', () => {
    const text = 'event:done\r\ndata:{"status":"OK"}\r\n\r\n';
    expect(parseAll([...text])).toEqual([{ event: 'done', data: '{"status":"OK"}', id: null }]);
  });

  it('accepts CR, LF and CRLF line endings, including a CRLF split between chunks', () => {
    expect(parseAll(['data:a\r', '\ndata:b\r\r'])).toEqual([{ event: 'message', data: 'a\nb', id: null }]);
    expect(parseAll(['data:x\n\n']).length).toBe(1);
  });

  it('ignores comments, retry and unknown fields', () => {
    const events = parseAll([': keep-alive\nretry: 1000\nfoo: bar\nevent: tool\ndata: {"name":"get_budget_status"}\n\n']);
    expect(events).toEqual([{ event: 'tool', data: '{"name":"get_budget_status"}', id: null }]);
  });

  it('passes unknown event names through for the caller to ignore', () => {
    expect(parseAll(['event: surprise\ndata: {}\n\n'])[0]?.event).toBe('surprise');
  });

  it('does not dispatch events without data, and resets the name afterwards', () => {
    expect(parseAll(['event: ping\n\ndata: x\n\n'])).toEqual([{ event: 'message', data: 'x', id: null }]);
  });

  it('tracks the last event id', () => {
    expect(parseAll(['id: 7\ndata: a\n\ndata: b\n\n']).map((e) => e.id)).toEqual(['7', '7']);
  });

  it('drops an unterminated event at the end of the stream', () => {
    expect(parseAll(['data: complete\n\ndata: partial'])).toEqual([{ event: 'message', data: 'complete', id: null }]);
  });

  it('strips a leading byte order mark', () => {
    expect(parseAll(['﻿data: x\n\n'])[0]?.data).toBe('x');
  });
});

describe('readSse', () => {
  it('decodes UTF-8 split across byte chunks', async () => {
    const bytes = new TextEncoder().encode('event: delta\ndata: {"text":"₹1,00,000"}\n\n');
    const rupee = bytes.indexOf(0xe2);
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(bytes.slice(0, rupee + 1));
        controller.enqueue(bytes.slice(rupee + 1));
        controller.close();
      },
    });
    const events: SseEvent[] = [];
    for await (const e of readSse(stream)) events.push(e);
    expect(events).toEqual([{ event: 'delta', data: '{"text":"₹1,00,000"}', id: null }]);
  });
});
