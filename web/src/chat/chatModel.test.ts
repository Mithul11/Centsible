import { describe, expect, it } from 'vitest';
import {
  applyChatEvent,
  buildHistory,
  mentionsProposal,
  outcomeNotice,
  progressLabel,
  toChatEvent,
  type AssistantMessage,
  type ChatMessage,
} from './chatModel';

const streaming = (): AssistantMessage => ({
  id: 'a',
  role: 'assistant',
  text: '',
  state: 'streaming',
  stage: null,
  agent: null,
  tools: [],
  outcome: null,
  errorMessage: null,
});

describe('toChatEvent', () => {
  it('maps the known events', () => {
    expect(toChatEvent({ event: 'status', data: '{"stage":"routing"}', id: null })).toEqual({ type: 'status', stage: 'routing' });
    expect(toChatEvent({ event: 'route', data: '{"agent":"insights","classifiedByModel":true}', id: null })).toEqual({
      type: 'route',
      agent: 'insights',
      classifiedByModel: true,
    });
    expect(toChatEvent({ event: 'tool', data: '{"name":"get_budget_status"}', id: null })).toEqual({ type: 'tool', name: 'get_budget_status' });
    expect(toChatEvent({ event: 'delta', data: '{"text":"You spent "}', id: null })).toEqual({ type: 'delta', text: 'You spent ' });
    expect(toChatEvent({ event: 'done', data: '{"status":"OK","agent":null,"toolCalls":["a",1]}', id: null })).toEqual({
      type: 'done',
      status: 'OK',
      agent: null,
      toolCalls: ['a'],
    });
    expect(toChatEvent({ event: 'error', data: '{"message":"Try again."}', id: null })).toEqual({ type: 'error', message: 'Try again.' });
  });

  it('ignores unknown events and malformed data', () => {
    expect(toChatEvent({ event: 'heartbeat', data: '{}', id: null })).toBeNull();
    expect(toChatEvent({ event: 'delta', data: 'not json', id: null })).toBeNull();
    expect(toChatEvent({ event: 'delta', data: '{"text":5}', id: null })).toBeNull();
    expect(toChatEvent({ event: 'done', data: '[]', id: null })).toBeNull();
  });
});

describe('applyChatEvent', () => {
  it('builds a reply from a stream', () => {
    let m = streaming();
    m = applyChatEvent(m, { type: 'status', stage: 'routing' });
    expect(progressLabel(m)).toBe('Routing…');
    m = applyChatEvent(m, { type: 'route', agent: 'insights', classifiedByModel: false });
    expect(progressLabel(m)).toBe('Asking the insights agent…');
    m = applyChatEvent(m, { type: 'tool', name: 'get_budget_status' });
    expect(progressLabel(m)).toBe('Using get_budget_status…');
    m = applyChatEvent(m, { type: 'delta', text: 'Groceries: ' });
    m = applyChatEvent(m, { type: 'delta', text: '₹4,500.00 left.' });
    m = applyChatEvent(m, { type: 'done', status: 'OK', agent: 'insights', toolCalls: ['get_budget_status'] });
    expect(m).toMatchObject({ state: 'done', text: 'Groceries: ₹4,500.00 left.', outcome: 'OK', agent: 'insights' });
    // Events after done are ignored.
    expect(applyChatEvent(m, { type: 'delta', text: 'more' }).text).toBe('Groceries: ₹4,500.00 left.');
  });

  it('drops partial text on error', () => {
    const m = applyChatEvent(applyChatEvent(streaming(), { type: 'delta', text: 'partial' }), { type: 'error', message: 'Failed.' });
    expect(m).toMatchObject({ state: 'error', text: '', errorMessage: 'Failed.' });
  });
});

describe('outcomeNotice', () => {
  it('explains each status', () => {
    expect(outcomeNotice('OK')).toBeNull();
    expect(outcomeNotice('FAILED_VERIFICATION')?.title).toBe('Answer withheld');
    expect(outcomeNotice('NOT_PERMITTED')?.detail).toContain('scopes');
    expect(outcomeNotice('BLOCKED')?.tone).toBe('error');
    expect(outcomeNotice('SOMETHING_NEW')?.detail).toContain('SOMETHING_NEW');
  });
});

describe('mentionsProposal', () => {
  it('detects proposal tools or wording in finished replies only', () => {
    const done = { ...streaming(), state: 'done' as const, outcome: 'OK' };
    expect(mentionsProposal({ ...done, tools: ['propose_planned_event'] })).toBe(true);
    expect(mentionsProposal({ ...done, text: "I've created a proposal for you to review." })).toBe(true);
    expect(mentionsProposal({ ...done, text: 'Your budget is fine.' })).toBe(false);
    expect(mentionsProposal({ ...streaming(), text: 'proposal' })).toBe(false);
  });
});

describe('buildHistory', () => {
  const user = (id: string, text: string): ChatMessage => ({ id, role: 'user', text });
  const reply = (id: string, text: string, outcome = 'OK'): ChatMessage => ({ ...streaming(), id, text, state: 'done', outcome });

  it('keeps only successful exchanges, oldest first', () => {
    const history = buildHistory([
      user('1', 'q1'),
      reply('2', 'a1'),
      user('3', 'q2'),
      reply('4', 'withheld', 'FAILED_VERIFICATION'),
      user('5', 'q3'),
      reply('6', 'a3'),
    ]);
    expect(history).toEqual([
      { role: 'USER', content: 'q1' },
      { role: 'ASSISTANT', content: 'a1' },
      { role: 'USER', content: 'q3' },
      { role: 'ASSISTANT', content: 'a3' },
    ]);
  });

  it('sends at most 10 turns and cuts long messages to 2000 characters', () => {
    const messages: ChatMessage[] = [];
    for (let i = 0; i < 8; i++) messages.push(user(`u${i}`, `q${i}`), reply(`r${i}`, `a${i}`));
    messages.push(user('long', 'x'.repeat(2500)), reply('lr', 'ok'));
    const history = buildHistory(messages);
    expect(history).toHaveLength(10);
    expect(history[0]).toEqual({ role: 'USER', content: 'q4' });
    expect(history[8]?.content).toHaveLength(2000);
  });
});
