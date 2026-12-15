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
/* jshint module: true, node: true, browser: true */
/* globals AbortController, DOMException, ReadableStream */
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const SCRIPT = readFileSync(new URL('../../../webjar/aillm.js', import.meta.url), 'utf8');

// aillm.js is a plain script, as the browser loads it: it is run in a context of its own, which gets the browser
// APIs it uses, and its global class is read back from that context.
function loadScript(fetch) {
  const context = {
    window: {},
    fetch,
    console: { error: vi.fn(), log: vi.fn() },
    TextDecoder,
    DOMException
  };
  const ChatCompletionRequest = runInNewContext(`${SCRIPT}\nChatCompletionRequest`, context);
  return { api: context.window.XWikiAiAPI, ChatCompletionRequest, console: context.console };
}

// A response whose body arrives in the given parts, the way a stream of server-sent events does. A part is a text,
// sent encoded in UTF-8, or the bytes to send.
function streamedResponse(parts) {
  const encoder = new TextEncoder();
  const body = new ReadableStream({
    start(controller) {
      parts.forEach(part => controller.enqueue(typeof part === 'string' ? encoder.encode(part) : part));
      controller.close();
    }
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

function event(data) {
  return `data: ${JSON.stringify(data)}\n\n`;
}

function contentChunk(content) {
  return { choices: [{ index: 0, delta: { content } }] };
}

describe('ChatCompletionRequest', () => {
  let ChatCompletionRequest;

  beforeEach(() => {
    ({ ChatCompletionRequest } = loadScript(vi.fn()));
  });

  it('serializes the model, the messages and the stream flag', () => {
    const messages = [{ role: 'user', content: 'Hello' }];

    const json = new ChatCompletionRequest('AI.Models.Chat', 0.5, messages, true).toJSON();

    expect(json).toEqual({ model: 'AI.Models.Chat', messages, stream: true, temperature: 0.5 });
  });

  it('leaves out an unset temperature, so that the provider applies its own default', () => {
    const json = new ChatCompletionRequest('AI.Models.Chat', null, [], false).toJSON();

    expect(json).not.toHaveProperty('temperature');
  });

  it.each([
    ['a blank model', [' ', null, [], false], 'Model must be a non-empty string.'],
    ['a temperature above 2', ['m', 2.5, [], false], 'Temperature must be a number between 0 and 2.'],
    ['a message without content', ['m', null, [{ role: 'user' }], false],
      'Messages must be an array of objects with "role" and "content" strings.'],
    ['a stream flag that is no boolean', ['m', null, [], 'yes'], 'Stream must be a boolean value.']
  ])('refuses %s', (description, args, message) => {
    expect(() => new ChatCompletionRequest(...args)).toThrow(message);
  });

  it('adds a message', () => {
    const request = new ChatCompletionRequest('m', null, [], false);

    request.addMessage('system', 'Be brief.');

    expect(request.messages).toEqual([{ role: 'system', content: 'Be brief.' }]);
  });

  it.each([
    ['an unknown role', 'tool', 'x', 'Role must be either "system", "user" or "assistant".'],
    ['a blank content', 'user', ' ', 'Content must be a non-empty string.']
  ])('refuses to add a message with %s', (description, role, content, message) => {
    const request = new ChatCompletionRequest('m', null, [], false);

    expect(() => request.addMessage(role, content)).toThrow(message);
  });
});

describe('XWikiAiAPI', () => {
  let fetch;
  let api;
  let ChatCompletionRequest;

  beforeEach(() => {
    fetch = vi.fn();
    ({ api, ChatCompletionRequest } = loadScript(fetch));
    api.setBaseURL('/xwiki');
    api.setWikiName('sub wiki');
  });

  it('fetches the models of the wiki', async () => {
    fetch.mockResolvedValue(Response.json({ data: [{ id: 'AI.Models.Chat', name: 'Chat' }] }));

    const models = await api.getModels();

    expect(models.data).toEqual([{ id: 'AI.Models.Chat', name: 'Chat' }]);
    expect(fetch).toHaveBeenCalledWith('/xwiki/rest/wikis/sub%20wiki/aiLLM/v1/models?media=json',
      { method: 'GET', headers: { 'Content-Type': 'application/json' } });
  });

  it('authenticates with the API key when one is set', async () => {
    fetch.mockResolvedValue(Response.json({ data: [] }));
    const keyChanged = vi.fn();
    api.onApiKeyChange(keyChanged);

    api.setApiKey('secret');
    await api.getModels();

    expect(keyChanged).toHaveBeenCalledWith('secret');
    expect(fetch.mock.calls[0][1].headers).toEqual({ 'Content-Type': 'application/json',
      Authorization: 'Bearer secret' });
  });

  it('fails when the models cannot be fetched', async () => {
    fetch.mockResolvedValue(new Response('', { status: 500 }));

    await expect(api.getModels()).rejects.toThrow('Network response was not ok');
  });

  it('accepts only a ChatCompletionRequest', async () => {
    await expect(api.getCompletions({ model: 'm' })).rejects
      .toThrow('The request must be an instance of ChatCompletionRequest');
    expect(fetch).not.toHaveBeenCalled();
  });

  it('sends a chat request and returns the whole answer', async () => {
    const answer = { choices: [{ message: { role: 'assistant', content: 'Hi' } }] };
    fetch.mockResolvedValue(Response.json(answer));
    const onMessage = vi.fn();
    const request = new ChatCompletionRequest('m', null, [{ role: 'user', content: 'Hello' }], false);

    const result = await api.getCompletions(request, onMessage);

    expect(result).toEqual(answer);
    expect(onMessage).toHaveBeenCalledWith(answer);
    const [url, options] = fetch.mock.calls[0];
    expect(url).toBe('/xwiki/rest/wikis/sub%20wiki/aiLLM/v1/chat/completions?media=json');
    expect(options.method).toBe('POST');
    expect(JSON.parse(options.body)).toEqual({ model: 'm', messages: [{ role: 'user', content: 'Hello' }],
      stream: false });
  });

  it('fails with the error the server reports in its answer', async () => {
    fetch.mockResolvedValue(Response.json({ error: { message: 'Unknown model' } }));
    const request = new ChatCompletionRequest('m', null, [], false);

    await expect(api.getCompletions(request)).rejects.toThrow('Unknown model');
  });

  it('fails with the status of a failed chat request', async () => {
    fetch.mockResolvedValue(new Response('', { status: 503, statusText: 'Service Unavailable' }));
    const request = new ChatCompletionRequest('m', null, [], false);

    await expect(api.getCompletions(request)).rejects.toThrow('Network response was not ok: Service Unavailable');
  });

  it('passes on every part of a streamed answer and returns its usage', async () => {
    const usage = { 'prompt_tokens': 3, 'completion_tokens': 2 };
    // An event split across two reads, and the usage in the last event before the end marker.
    const second = event(contentChunk('lo'));
    fetch.mockResolvedValue(streamedResponse([
      event(contentChunk('Hel')) + second.substring(0, 10),
      second.substring(10) + event({ choices: [], usage }),
      'data: [DONE]\n\n'
    ]));
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    const result = await api.getCompletions(request, chunk => parts.push(chunk.choices[0].delta.content));

    expect(parts.join('')).toBe('Hello');
    expect(result).toEqual(usage);
  });

  it('passes on a part of a streamed answer whose text contains "data: "', async () => {
    // The text of a found page, which XWiki adds to the answer as its context: here a parameter list containing
    // "data: ".
    const context = [{ content: 'Parameters:\n- data: A required string\n- name: data: ' }];
    fetch.mockResolvedValue(streamedResponse([
      event({ choices: [{ index: 0, delta: { content: 'Hel', context } }] }),
      event(contentChunk('lo, data: 1')),
      'data: [DONE]\n\n'
    ]));
    const chunks = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    await api.getCompletions(request, chunk => chunks.push(chunk.choices[0].delta));

    expect(chunks).toEqual([{ content: 'Hel', context }, { content: 'lo, data: 1' }]);
  });

  it('passes on every part of a streamed answer that arrives in one read', async () => {
    fetch.mockResolvedValue(streamedResponse([
      event(contentChunk('Hel')) + event(contentChunk('lo')) + 'data: [DONE]\n\n'
    ]));
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    await api.getCompletions(request, chunk => parts.push(chunk.choices[0].delta.content));

    expect(parts).toEqual(['Hel', 'lo']);
  });

  it('passes on a streamed answer whose lines end with CR LF', async () => {
    fetch.mockResolvedValue(streamedResponse([
      `data: ${JSON.stringify(contentChunk('Hel'))}\r\n\r\ndata: ${JSON.stringify(contentChunk('lo'))}\r`,
      '\n\r\ndata: [DONE]\r\n\r\n'
    ]));
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    await api.getCompletions(request, chunk => parts.push(chunk.choices[0].delta.content));

    expect(parts).toEqual(['Hel', 'lo']);
  });

  it('decodes a character whose bytes are split between two reads of a streamed answer', async () => {
    const bytes = new TextEncoder().encode(event(contentChunk('Grüße')) + 'data: [DONE]\n\n');
    // Between the two bytes of the "ü" (C3 BC in UTF-8).
    const split = bytes.indexOf(0xC3) + 1;
    fetch.mockResolvedValue(streamedResponse([bytes.subarray(0, split), bytes.subarray(split)]));
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    await api.getCompletions(request, chunk => parts.push(chunk.choices[0].delta.content));

    expect(parts).toEqual(['Grüße']);
  });

  it('passes on the last part of a streamed answer that has no end marker', async () => {
    fetch.mockResolvedValue(streamedResponse([event(contentChunk('Hel')), event(contentChunk('lo'))]));
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    await api.getCompletions(request, chunk => parts.push(chunk.choices[0].delta.content));

    expect(parts.join('')).toBe('Hello');
  });

  it('passes on the last part of a streamed answer whose last line has no line break', async () => {
    fetch.mockResolvedValue(streamedResponse([event(contentChunk('Hel')),
      `data: ${JSON.stringify(contentChunk('lo'))}`]));
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    await api.getCompletions(request, chunk => parts.push(chunk.choices[0].delta.content));

    expect(parts).toEqual(['Hel', 'lo']);
  });

  it('fails with an error reported in a streamed answer', async () => {
    fetch.mockResolvedValue(streamedResponse([event(contentChunk('Hel')), event({ error: { message: 'Overloaded' } }),
      'data: [DONE]\n\n']));
    const request = new ChatCompletionRequest('m', null, [], true);

    await expect(api.getCompletions(request, () => {})).rejects.toThrow('Overloaded');
  });

  it('stops reading a streamed answer once it is aborted', async () => {
    fetch.mockResolvedValue(streamedResponse([event(contentChunk('Hel')), event(contentChunk('lo'))]));
    const controller = new AbortController();
    const parts = [];
    const request = new ChatCompletionRequest('m', null, [], true);

    const result = api.getCompletions(request, chunk => {
      parts.push(chunk.choices[0].delta.content);
      controller.abort();
    }, controller.signal);

    await expect(result).rejects.toThrow('Aborted');
    expect(parts).toEqual(['Hel']);
  });
});
