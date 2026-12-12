/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
/* jshint module: true, node: true */
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const SCRIPT = readFileSync(new URL('../../../webjar/conversation.js', import.meta.url), 'utf8');

// conversation.js is a plain script, as the browser loads it: it is run in a context of its own, and the global it
// defines is read back from that context.
function loadScript(globals = {}) {
  const context = { window: {}, ...globals };
  runInNewContext(SCRIPT, context);
  return context.window.XWikiLLMConversation;
}

describe('conversation.js', () => {
  it('registers as the AMD module xwiki-llm-conversation where RequireJS is loaded', () => {
    const define = vi.fn();
    define.amd = {};

    const conversation = loadScript({ define });

    expect(define).toHaveBeenCalledTimes(1);
    const [name, dependencies, factory] = define.mock.calls[0];
    expect(name).toBe('xwiki-llm-conversation');
    expect(dependencies).toEqual([]);
    expect(factory()).toBe(conversation);
  });
});

// Messages whose content the estimate counts as the given number of tokens: three characters of Latin text each.
function question(tokens) {
  return { role: 'user', content: 'q'.repeat(tokens * 3) };
}

function answer(tokens) {
  return { role: 'assistant', content: 'a'.repeat(tokens * 3) };
}

describe('estimateTokens', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('counts one token per three characters of other text, rounded up', () => {
    expect(conversation.estimateTokens('abc')).toBe(1);
    expect(conversation.estimateTokens('abcdefg')).toBe(3);
  });

  it.each([
    ['Chinese', '你好世界', 4],
    ['Japanese hiragana', 'こんにちは', 5],
    ['Japanese katakana', 'カタカナ', 4],
    ['Korean', '안녕하세요', 5],
    ['Chinese with fullwidth punctuation', '你好。', 3]
  ])('counts one token per %s character', (description, text, tokens) => {
    expect(conversation.estimateTokens(text)).toBe(tokens);
  });

  it('counts mixed text by script', () => {
    // 2 Chinese characters, and 7 other characters ("Hello " and "!"), which make 3 tokens.
    expect(conversation.estimateTokens('Hello 世界!')).toBe(5);
  });

  it('counts a character outside the Basic Multilingual Plane once', () => {
    // A Chinese character of the CJK Unified Ideographs Extension B, and three emoji: one character each, although
    // JavaScript strings hold each of them as two UTF-16 code units.
    expect(conversation.estimateTokens('𠀀')).toBe(1);
    expect(conversation.estimateTokens('😀😀😀')).toBe(1);
  });

  it('counts no tokens for an empty message', () => {
    expect(conversation.estimateTokens('')).toBe(0);
  });
});

describe('conversationBudget', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('leaves a quarter of the context size as margin', () => {
    expect(conversation.conversationBudget(4096)).toBe(3072);
    expect(conversation.conversationBudget(1001)).toBe(750);
  });

  it.each([
    ['0', 0],
    ['a negative number', -1],
    ['undefined', undefined],
    ['null', null],
    ['NaN', Number.NaN]
  ])('returns null for a model without context size (%s)', (description, contextLength) => {
    expect(conversation.conversationBudget(contextLength)).toBeNull();
  });
});

describe('fitConversation', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('sends the whole conversation while it fits', () => {
    const messages = [question(10), answer(10), question(10)];

    expect(conversation.fitConversation(messages, 30)).toEqual({ messages, omitted: 0 });
  });

  it('sends the whole conversation without a budget', () => {
    const messages = [question(1000), answer(1000), question(1000)];

    expect(conversation.fitConversation(messages, null)).toEqual({ messages, omitted: 0 });
  });

  it('leaves out the oldest question/answer pairs until the rest takes at most 60 % of the budget', () => {
    // 110 tokens for a budget of 100: leaving out one pair would be enough to fit (70), but the rest has to take
    // at most 60.
    const messages = [question(20), answer(20), question(20), answer(20), question(20), answer(20), question(10)];

    expect(conversation.fitConversation(messages, 100)).toEqual({ messages: messages.slice(4), omitted: 4 });
  });

  it('keeps the same first message for the following questions until the budget is exceeded again', () => {
    // Each question of 10 tokens gets an answer of 10 tokens; the omitted messages of each question are recorded.
    const messages = [];
    const omitted = [];
    for (let i = 0; i < 9; i++) {
      messages.push(question(10));
      omitted.push(conversation.fitConversation(messages, 100).omitted);
      messages.push(answer(10));
    }

    // The 6th question makes 110 tokens: 3 pairs are left out (50 tokens left). The 9th makes 110 again.
    expect(omitted).toEqual([0, 0, 0, 0, 0, 6, 6, 6, 12]);
  });

  it('leaves out an old pair that alone takes more than 60 % of the budget', () => {
    const messages = [question(5), answer(70), question(10), answer(20), question(10)];

    expect(conversation.fitConversation(messages, 100)).toEqual({ messages: messages.slice(2), omitted: 2 });
  });

  it('leaves out a question together with its answer, so that the selected messages start with a question', () => {
    // Leaving out messages one by one would stop at the answer of the second question (56 tokens left).
    const messages = [question(10), answer(5), question(40), answer(10), question(46)];

    expect(conversation.fitConversation(messages, 100)).toEqual({ messages: messages.slice(4), omitted: 4 });
  });

  it('never leaves out the current question, even when it alone exceeds the budget', () => {
    const messages = [question(5), answer(10), question(150)];

    expect(conversation.fitConversation(messages, 100)).toEqual({ messages: messages.slice(2), omitted: 2 });
    expect(conversation.fitConversation([question(150)], 100)).toEqual({ messages: [question(150)], omitted: 0 });
  });

  it('leaves out a question without answer on its own', () => {
    // The first question got no answer (the request was stopped or failed).
    const messages = [question(50), question(10), answer(10), question(35)];

    expect(conversation.fitConversation(messages, 100)).toEqual({ messages: messages.slice(1), omitted: 1 });
  });

  it('sends earlier messages again with a larger budget, as for a model with a larger context', () => {
    const messages = [question(20), answer(20), question(20), answer(20), question(20), answer(20), question(10)];

    expect(conversation.fitConversation(messages, 1000)).toEqual({ messages, omitted: 0 });
  });
});
