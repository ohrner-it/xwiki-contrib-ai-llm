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
 * Builds the messages of a chat conversation and fits them into the context size of a model: questions with the
 * message the server sent to the model for them, answers without the sources the server put in front of them, and the
 * sources of an answer to show beside it; estimates the length of the messages in tokens and selects the latest
 * messages that fit, keeping track of which models keep the search results in the conversation. Defined as
 * window.XWikiLLMConversation and, where RequireJS is loaded, as the AMD module xwiki-llm-conversation. The script has
 * no side effect besides defining them, so a page may load it more than once.
 *
 * The messages of a conversation are those of a chat completion request, {role, content}, the content being the
 * question as typed or the answer of the model. A question keeps the message the server sent to the model for it in its
 * property sent_user_message (see ChatMessage#getSentUserMessage in the models API), an answer may have display
 * properties (see answerMessage).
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
   * @param {string} typed the question as the user typed it
   * @param {?string} sent the question as the server sent it to the model, if it returned it
   * @return {{role: string, content: string, sent_user_message: ?string}} the question to store in the conversation:
   *   the question as typed, with the message the server sent when it differs
   */
  function userMessage(typed, sent) {
    if (typeof sent === 'string' && sent !== typed) {
      return { role: 'user', content: typed, sent_user_message: sent };
    }
    return { role: 'user', content: typed };
  }

  /**
   * @param {string} content the content of the answer: in a streamed answer, the content of all its chunks
   * @param {?string} sourcesText the text the server put in front of the answer (sources_text of the answer, of the
   *   first chunk of a streamed answer), if any
   * @param {?{sources: Array<string>, model: string, responseTime: number}} display the display properties of the
   *   answer: what the chat shows with it apart from its content, to show it again when the conversation is loaded,
   *   that is, the sources of the answer (see answerSources), the name of the model and the response time in seconds;
   *   never sent to the server (see toRequestMessages)
   * @return {{role: string, content: string, display: (Object|undefined)}} the answer to store in the conversation,
   *   without that text, so that the model does not get the sources again, and with its display properties in the
   *   property display, if given
   */
  function answerMessage(content, sourcesText, display) {
    const withSources = typeof sourcesText === 'string' && sourcesText !== '' && content.startsWith(sourcesText);
    const answer = { role: 'assistant', content: withSources ? content.substring(sourcesText.length) : content };
    return display ? { ...answer, display } : answer;
  }

  /**
   * @param {?Array<{url: ?string}>} context the search results the server sent to the model with the question
   *   (context of the answer, of the first chunk of a streamed answer), if any
   * @return {Array<string>} the sources of the answer to show: the URL of each page of the search results, once, in
   *   their order, as the server lists them in front of the answer; only http and https URLs, which a link can open
   *   without running anything
   */
  function answerSources(context) {
    const urls = (context ?? []).map(result => result.url).filter(url => /^https?:\/\//i.test(url ?? ''));
    return [...new Set(urls)];
  }

  /**
   * Keeps track of which models keep the search results in the conversation, that is, get the questions as the server
   * sent them (sent_user_message) in place of the questions as typed: a model does when it returned the question as
   * sent with its latest answer. A model that has not answered yet is taken for one that does, so that the length of
   * a request is never estimated too low.
   *
   * @return {{learn: function(string, ?string), keeps: function(string): boolean}} learn(model, sentUserMessage)
   *   records an answer of a model, with the sent_user_message it returned, if any; keeps(model) tells whether the
   *   model keeps the search results
   */
  function searchResultsKeeping() {
    const keepingByModel = new Map();
    return {
      learn: (model, sentUserMessage) => keepingByModel.set(model, typeof sentUserMessage === 'string'),
      keeps: model => keepingByModel.get(model) ?? true
    };
  }

  /**
   * @param {Array<{role: string, content: string, sent_user_message: ?string}>} messages messages of the conversation
   * @return {Array<{role: string, content: string, sent_user_message: ?string}>} the messages for a chat completion
   *   request: their role, their content and the message the server sent for a question, as the chat completion API
   *   refuses other properties, such as the display properties of an answer (see answerMessage)
   */
  function toRequestMessages(messages) {
    return messages.map(({ role, content, sent_user_message: sent }) =>
      (typeof sent === 'string' ? { role, content, sent_user_message: sent } : { role, content }));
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
   * as it was made for each earlier question, so nothing has to be stored between questions. For a model that keeps
   * the search results, a question stored with the message the server sent for it counts as typed for its own
   * request and as the server sent it for the following ones, so that a request starts with the previous one until
   * the oldest messages are next left out; for another model, the server sends the questions as typed.
   *
   * @param {Array<{role: string, content: string, sent_user_message: ?string}>} messages the user and assistant
   *   messages of the conversation, ending with the current question, without the system message
   * @param {?number} budget the number of tokens the conversation may take (see conversationBudget), or null to
   *   select all messages
   * @param {boolean} keepsSearchResults whether the model keeps the search results in the conversation, so that the
   *   server sends it the questions as it sent them before (see searchResultsKeeping)
   * @return {{messages: Array, omitted: number}} the selected messages, which start with a question and always
   *   include the current question, and the number of messages left out before them
   */
  function fitConversation(messages, budget, keepsSearchResults) {
    if (budget === null || budget === undefined) {
      return { messages: messages.slice(), omitted: 0 };
    }
    // As the server sends the messages with the following questions.
    const tokens = messages.map(message =>
      estimateTokens((keepsSearchResults ? message.sent_user_message : null) ?? message.content));
    let start = 0;
    let length = 0;
    messages.forEach((message, index) => {
      // The question as typed, before the server added its documents.
      const typedTokens = estimateTokens(message.content);
      length += typedTokens;
      // A request of this question would be too long: leave out whole questions with their answers.
      if (message.role === 'user' && length > budget) {
        while (length > budget * TRIMMED_SHARE && start < index) {
          const next = nextQuestion(messages, start, index);
          length -= tokens.slice(start, next).reduce((sum, count) => sum + count, 0);
          start = next;
        }
      }
      length += tokens[index] - typedTokens;
    });
    return { messages: messages.slice(start), omitted: start };
  }

  const conversation = {
    estimateTokens, conversationBudget, fitConversation, userMessage, answerMessage, answerSources,
    searchResultsKeeping, toRequestMessages
  };
  window.XWikiLLMConversation = conversation;
  // A named module, so that loading the script with a script element on a page with RequireJS works as well.
  if (typeof define === 'function' && define.amd) {
    define('xwiki-llm-conversation', [], () => conversation);
  }
}());
