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

    expect(conversation.fitConversation(messages, 30, false)).toEqual({ messages, omitted: 0 });
  });

  it('sends the whole conversation without a budget', () => {
    const messages = [question(1000), answer(1000), question(1000)];

    expect(conversation.fitConversation(messages, null, false)).toEqual({ messages, omitted: 0 });
  });

  it('leaves out the oldest question/answer pairs until the rest takes at most 60 % of the budget', () => {
    // 110 tokens for a budget of 100: leaving out one pair would be enough to fit (70), but the rest has to take
    // at most 60.
    const messages = [question(20), answer(20), question(20), answer(20), question(20), answer(20), question(10)];

    expect(conversation.fitConversation(messages, 100, false)).toEqual({ messages: messages.slice(4), omitted: 4 });
  });

  it('keeps the same first message for the following questions until the budget is exceeded again', () => {
    // Each question of 10 tokens gets an answer of 10 tokens; the omitted messages of each question are recorded.
    const messages = [];
    const omitted = [];
    for (let i = 0; i < 9; i++) {
      messages.push(question(10));
      omitted.push(conversation.fitConversation(messages, 100, false).omitted);
      messages.push(answer(10));
    }

    // The 6th question makes 110 tokens: 3 pairs are left out (50 tokens left). The 9th makes 110 again.
    expect(omitted).toEqual([0, 0, 0, 0, 0, 6, 6, 6, 12]);
  });

  it('leaves out an old pair that alone takes more than 60 % of the budget', () => {
    const messages = [question(5), answer(70), question(10), answer(20), question(10)];

    expect(conversation.fitConversation(messages, 100, false)).toEqual({ messages: messages.slice(2), omitted: 2 });
  });

  it('leaves out a question together with its answer, so that the selected messages start with a question', () => {
    // Leaving out messages one by one would stop at the answer of the second question (56 tokens left).
    const messages = [question(10), answer(5), question(40), answer(10), question(46)];

    expect(conversation.fitConversation(messages, 100, false)).toEqual({ messages: messages.slice(4), omitted: 4 });
  });

  it('never leaves out the current question, even when it alone exceeds the budget', () => {
    const messages = [question(5), answer(10), question(150)];

    expect(conversation.fitConversation(messages, 100, false)).toEqual({ messages: messages.slice(2), omitted: 2 });
    expect(conversation.fitConversation([question(150)], 100, false))
      .toEqual({ messages: [question(150)], omitted: 0 });
  });

  it('leaves out a question without answer on its own', () => {
    // The first question got no answer (the request was stopped or failed).
    const messages = [question(50), question(10), answer(10), question(35)];

    expect(conversation.fitConversation(messages, 100, false)).toEqual({ messages: messages.slice(1), omitted: 1 });
  });

  it('sends earlier messages again with a larger budget, as for a model with a larger context', () => {
    const messages = [question(20), answer(20), question(20), answer(20), question(20), answer(20), question(10)];

    expect(conversation.fitConversation(messages, 1000, false)).toEqual({ messages, omitted: 0 });
  });
});

// A question as the client stores it once the server returned it with the given number of tokens of documents.
function sentQuestion(typed, documentTokens) {
  return { ...typed, 'sent_user_message': 'd'.repeat(documentTokens * 3) + typed.content };
}

describe('fitConversation with questions stored with the message the server sent', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('replays the selection with each question as it was sent, before the server added its documents', () => {
    // Each question of 10 tokens is stored with 30 tokens of documents and gets an answer of 10 tokens.
    const messages = [];
    const selections = [];
    for (let i = 0; i < 9; i++) {
      const typed = question(10);
      messages.push(typed);
      selections.push(conversation.fitConversation(messages, 200, true));
      messages[messages.length - 1] = sentQuestion(typed, 30);
      messages.push(answer(10));
    }

    // The 5th question makes 210 tokens: 2 pairs are left out (110 tokens left), and the 6th question, which makes
    // 160 tokens with the documents of the 5th, keeps that selection. The 7th and the 9th make 210 again.
    expect(selections.map(selection => selection.omitted)).toEqual([0, 0, 0, 0, 4, 4, 8, 8, 12]);
    // Between two trims, each request starts with the previous one: the earlier questions as the server sent them.
    for (let i = 1; i < selections.length; i++) {
      if (selections[i].omitted === selections[i - 1].omitted) {
        const previous = selections[i - 1].messages.length;
        expect(selections[i].messages.slice(0, previous - 1)).toEqual(selections[i - 1].messages.slice(0, -1));
        expect(selections[i].messages[previous - 1].content).toBe(selections[i - 1].messages[previous - 1].content);
        expect(selections[i].messages[previous - 1]).toHaveProperty('sent_user_message');
      }
    }
  });

  it('counts the questions as typed for a model that does not keep the search results', () => {
    // As the server sends this model the questions as typed: 50 tokens, where the documents would make 110.
    const messages = [sentQuestion(question(10), 30), answer(10), sentQuestion(question(10), 30), answer(10),
      question(10)];

    expect(conversation.fitConversation(messages, 100, false)).toEqual({ messages, omitted: 0 });
    expect(conversation.fitConversation(messages, 100, true).omitted).toBe(2);
  });
});

describe('searchResultsKeeping', () => {
  let keeping;

  beforeEach(() => {
    keeping = loadScript().searchResultsKeeping();
  });

  it('takes a model that returned the question as sent for one that keeps the search results', () => {
    keeping.learn('AI.Models.a', 'Documents and How?');

    expect(keeping.keeps('AI.Models.a')).toBe(true);
  });

  it.each([
    ['null', null],
    ['undefined', undefined]
  ])('takes a model that returned no question as sent (%s) for one that does not keep them', (description, sent) => {
    keeping.learn('AI.Models.a', sent);

    expect(keeping.keeps('AI.Models.a')).toBe(false);
  });

  it('takes a model that has not answered yet for one that keeps them, so that the estimate is never too low', () => {
    keeping.learn('AI.Models.a', null);

    expect(keeping.keeps('AI.Models.b')).toBe(true);
  });

  it('goes by the latest answer of the model', () => {
    keeping.learn('AI.Models.a', null);
    keeping.learn('AI.Models.a', 'Documents and How?');

    expect(keeping.keeps('AI.Models.a')).toBe(true);
  });
});

describe('userMessage', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('keeps the message the server sent beside the question as typed', () => {
    expect(conversation.userMessage('How?', '<documents>\nx\n</documents>\n\nHow?'))
      .toEqual({ role: 'user', content: 'How?', 'sent_user_message': '<documents>\nx\n</documents>\n\nHow?' });
  });

  it('is the question as typed when the server sent no other message', () => {
    for (const sent of [undefined, null, 'How?']) {
      expect(conversation.userMessage('How?', sent)).toEqual({ role: 'user', content: 'How?' });
    }
  });
});

describe('answerMessage', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('is the answer without the sources the server put in front of it', () => {
    const sources = 'Sources: https://wiki/a \nhttps://wiki/b \n\n\n';

    expect(conversation.answerMessage(sources + 'The answer.', sources))
      .toEqual({ role: 'assistant', content: 'The answer.' });
  });

  it('is the answer as received when the server put nothing in front of it', () => {
    for (const sources of [undefined, null, '']) {
      expect(conversation.answerMessage('Sources: of the answer.', sources))
        .toEqual({ role: 'assistant', content: 'Sources: of the answer.' });
    }
  });

  it('removes the given text only from the start of the answer', () => {
    const sources = 'Sources: https://wiki/a \n\n\n';

    expect(conversation.answerMessage('The answer.\n\n' + sources, sources))
      .toEqual({ role: 'assistant', content: 'The answer.\n\n' + sources });
  });

  it('stores the given display properties with the answer, without the sources text', () => {
    const sources = 'Sources: https://wiki/a \n\n\n';
    const display = { sources: ['https://wiki/a'], model: 'Model A', responseTime: 2.5 };

    expect(conversation.answerMessage(sources + 'The answer.', sources, display)).toEqual({ role: 'assistant',
      content: 'The answer.', display: { sources: ['https://wiki/a'], model: 'Model A', responseTime: 2.5 } });
  });
});

describe('answerSources', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('is the URL of each page of the search results sent with the question, once, in their order', () => {
    const context = [{ url: 'https://wiki/b', content: 'b1' }, { url: 'https://wiki/a', content: 'a' },
      { url: 'https://wiki/b', content: 'b2' }];

    expect(conversation.answerSources(context)).toEqual(['https://wiki/b', 'https://wiki/a']);
  });

  it('leaves out URLs that are not http or https, which a link would run', () => {
    const context = [{ url: 'data:text/html,x' }, { url: 'HTTP://wiki/a' }, {}, { url: 'ftp://wiki/b' }];

    expect(conversation.answerSources(context)).toEqual(['HTTP://wiki/a']);
  });

  it.each([
    ['undefined', undefined],
    ['null', null],
    ['empty', []]
  ])('is empty without search results (%s)', (description, context) => {
    expect(conversation.answerSources(context)).toEqual([]);
  });
});

describe('toRequestMessages', () => {
  let conversation;

  beforeEach(() => {
    conversation = loadScript();
  });

  it('sends the role, the content and the message the server sent for a question only', () => {
    // The chat completion API refuses properties of a message it does not know.
    const stored = [{ role: 'user', content: 'How?', 'sent_user_message': 'Documents and How?' },
      { role: 'assistant', content: 'Like this.', other: 1 }];

    expect(conversation.toRequestMessages(stored)).toEqual([
      { role: 'user', content: 'How?', 'sent_user_message': 'Documents and How?' },
      { role: 'assistant', content: 'Like this.' }]);
    expect(stored[1].other).toBe(1);
  });

  it('sends no display properties of an answer', () => {
    const display = { sources: ['https://wiki/a'], model: 'Model A', responseTime: 2.5 };
    const stored = [conversation.userMessage('How?', 'Documents and How?'),
      conversation.answerMessage('Like this.', null, display)];

    expect(conversation.toRequestMessages(stored)).toEqual([
      { role: 'user', content: 'How?', 'sent_user_message': 'Documents and How?' },
      { role: 'assistant', content: 'Like this.' }]);
  });
});
