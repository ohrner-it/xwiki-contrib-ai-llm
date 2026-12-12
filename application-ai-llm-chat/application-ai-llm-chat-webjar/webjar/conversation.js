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
/**
 * Fits the conversation of a chat into the context size of a model: estimates the length of the messages in tokens
 * and selects the latest messages that fit, as window.XWikiLLMConversation and, where RequireJS is loaded, as the AMD
 * module xwiki-llm-conversation. The script has no side effect besides defining them, so a page may load it more
 * than once.
 */
(function () {
  'use strict';

  // Characters of Chinese, Japanese and Korean text, which tokenizers count as about one token each: the scripts,
  // and the punctuation and fullwidth forms used with them.
  const CJK_CHARACTER = new RegExp('[\\p{Script=Han}\\p{Script=Hiragana}\\p{Script=Katakana}\\p{Script=Hangul}' +
    '\\p{Script=Bopomofo}\\u3000-\\u303F\\uFF00-\\uFFEF]', 'u');

  // Characters of other text per token: a conservative estimate, as English text averages about four.
  const CHARACTERS_PER_TOKEN = 3;

  // Share of the context size kept free for what the client does not see or cannot estimate: the system message,
  // the search results of the context search, and the answer.
  const MARGIN = 1 / 4;

  // Share of the budget the conversation takes after earlier messages were left out: leaving out a block, not just
  // enough for the next question, keeps the beginning of the conversation the same for the following questions, so
  // that AI servers with prefix caching can reuse it.
  const TRIMMED_SHARE = 0.6;

  /**
   * Estimates the number of tokens of a text, without the tokenizer of the model: one token per Chinese, Japanese
   * or Korean character, and one per three characters of other text.
   *
   * @param {string} text the text
   * @return {number} the estimated number of tokens
   */
  function estimateTokens(text) {
    let cjkCharacters = 0;
    let otherCharacters = 0;
    // for...of iterates over characters, not UTF-16 code units.
    for (const character of text) {
      if (CJK_CHARACTER.test(character)) {
        cjkCharacters++;
      } else {
        otherCharacters++;
      }
    }
    return cjkCharacters + Math.ceil(otherCharacters / CHARACTERS_PER_TOKEN);
  }

  /**
   * @param {?number} contextLength the context size of the model in tokens, as the models REST resource returns it
   *   ({@code context_length}), 0 when it is not configured
   * @return {?number} the number of tokens the conversation may take, or null when the model has no context size
   */
  function conversationBudget(contextLength) {
    if (!Number.isFinite(contextLength) || contextLength <= 0) {
      return null;
    }
    return Math.floor(contextLength * (1 - MARGIN));
  }

  /**
   * @return {number} the index of the first user message after the given index, or the end index when there is none
   *   before it
   */
  function nextQuestion(messages, index, end) {
    let next = index + 1;
    while (next < end && messages[next].role !== 'user') {
      next++;
    }
    return next;
  }

  /**
   * Selects the latest messages of a conversation that fit into a budget of tokens. When the conversation no longer
   * fits, the oldest questions with their answers are left out until the rest takes at most 60 % of the budget. The
   * result depends only on the conversation and the budget: the selection is replayed from the first question on,
   * as it was made for each earlier question, so nothing has to be stored between questions.
   *
   * @param {Array<{role: string, content: string}>} messages the user and assistant messages of the conversation,
   *   ending with the current question, without the system message
   * @param {?number} budget the number of tokens the conversation may take (see conversationBudget), or null to
   *   select all messages
   * @return {{messages: Array, omitted: number}} the selected messages, which start with a question and always
   *   include the current question, and the number of messages left out before them
   */
  function fitConversation(messages, budget) {
    if (budget === null || budget === undefined) {
      return { messages: messages.slice(), omitted: 0 };
    }
    const tokens = messages.map(message => estimateTokens(message.content));
    let start = 0;
    let length = 0;
    messages.forEach((message, index) => {
      length += tokens[index];
      // A request of this question would be too long: leave out whole questions with their answers.
      if (message.role === 'user' && length > budget) {
        while (length > budget * TRIMMED_SHARE && start < index) {
          const next = nextQuestion(messages, start, index);
          length -= tokens.slice(start, next).reduce((sum, count) => sum + count, 0);
          start = next;
        }
      }
    });
    return { messages: messages.slice(start), omitted: start };
  }

  const conversation = { estimateTokens, conversationBudget, fitConversation };
  window.XWikiLLMConversation = conversation;
  // A named module, so that loading the script with a script element on a page with RequireJS works as well.
  if (typeof define === 'function' && define.amd) {
    define('xwiki-llm-conversation', [], () => conversation);
  }
}());
