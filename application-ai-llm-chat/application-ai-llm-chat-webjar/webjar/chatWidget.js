// Initialize marked library
marked.use({ breaks: true });

// Model output must not trigger any fetch without a click: only the HTML profile is allowed and every
// URL-bearing element or attribute other than a link's href is dropped.
const CHAT_SANITIZE_OPTIONS = {
    USE_PROFILES: { html: true },
    FORBID_TAGS: ['style', 'img', 'picture', 'source', 'video', 'audio', 'track', 'embed', 'object', 'iframe'],
    FORBID_ATTR: ['src', 'srcset', 'style', 'poster', 'background', 'ping']
};

// Initialize variables
let currentRequest = null;
let abortController = null;
let conversationHistory = [];
// The models the user may chat with, by id, as the models REST resource describes them.
let modelsById = new Map();
// Number of messages of the conversation left out of the last request, to tell the user when it grows.
let omittedMessages = 0;
// The conversation functions of conversation.js of the chat WebJar, or null when the page did not load it before this
// script.
const llmConversation = window.XWikiLLMConversation ?? null;
// Which models keep the search results in the conversation, learned from their answers.
const searchResultsKeeping = llmConversation === null ? null : llmConversation.searchResultsKeeping();
let missingConversationScriptReported = false;
// Whether the user was told that the browser cannot keep the current conversation.
let conversationNotKeptReported = false;
let userSettings = {
    model: '',
    // null means "not set": the request carries no temperature and the model provider applies its own default.
    temperature: null,
    stream: true,
    settingsCollapsed: false,
    // Stored settings without a version predate the optional temperature, see loadUserSettings().
    version: 2
};
let chatHistory;
let chatStatus;
let chatInput;
let sendButton;
let stopButton;
let modelSelect;
let temperatureInput;
let streamCheckbox;
let chatWidget;
let toggleChatButton;
let settingsContainer;
let settingsToggle;
let newConvButton;
let isResizing = false;
let startX, startY, startWidth, startHeight;

// Get the script tag
const scriptTag = document.getElementById('chat-widget');

// Texts the page loading the widget translated (the attribute data-translations, a JSON object), the English ones
// otherwise. {0} is the number of messages left out.
const translations = {
    earlierMessagesLeftOut: 'This conversation has become too long for the model, which no longer receives its '
        + 'earliest messages ({0} in total). Start a new conversation if the model needs them.',
    conversationNotKept: 'This conversation has become too long for the browser to keep it: it is lost when you '
        + 'leave the page. Start a new conversation to keep the next one.',
    ...JSON.parse(scriptTag.dataset.translations || '{}')
};

XWikiAiAPI.setBaseURL(scriptTag.dataset.baseUrl || '');

// Set the wiki name
if (scriptTag && scriptTag.dataset.wikiName) {
    XWikiAiAPI.setWikiName(scriptTag.dataset.wikiName);
} else {
    // Set default wiki name to 'xwiki' if not provided
    XWikiAiAPI.setWikiName('xwiki');
}


// Create the chat widget HTML dynamically
function createChatWidget() {
    const chatWidgetElement = document.createElement('div');
    chatWidgetElement.id = 'chat-widget';
    chatWidgetElement.innerHTML = `
        <div id="resize-handle"></div>
        <div id="chat-widget-divider"></div>
        <div id="chat-container">
            <h2>XWiki AI Chat</h2>
            <div class="settings-container">
                <button id="new-conv">New</button>
                <button id="settings-toggle">Settings</button>
                <div class="settings-wrapper">
                    <div class="settings-top-line"></div>
                    <div class="settings">
                        <div>
                            <label for="model-select">Model:</label>
                            <select id="model-select"></select>
                        </div>
                        <div>
                            <label for="temperature-input">Temp:</label>
                            <input type="number" id="temperature-input" min="0" max="2" step="0.1" placeholder="default">
                        </div>
                        <div>
                            <label for="stream-checkbox">Stream:</label>
                            <input type="checkbox" id="stream-checkbox" checked>
                        </div>
                    </div>
                    <div class="settings-bottom-line"></div>
                </div>
            </div>
            <div id="chat-history"></div>
            <div id="chat-status" role="status"></div>
            <textarea id="chat-input" placeholder="Type your message..."></textarea>
            <div id="button-container">
                <button id="send-button">Send</button>
                <button id="stop-button" style="display: none;">Stop</button>
            </div>
        </div>
    `;
    document.body.appendChild(chatWidgetElement);
    return chatWidgetElement;
}

// Create the toggle chat button HTML dynamically
function createToggleChatButton() {
    const toggleChatButtonElement = document.createElement('button');
    toggleChatButtonElement.id = 'toggle-chat-button';
    toggleChatButtonElement.textContent = '✨ Chat';
    toggleChatButtonElement.setAttribute('aria-expanded', 'false');
    document.body.appendChild(toggleChatButtonElement);
    return toggleChatButtonElement;
}

// Build a list of links to the sources of an answer (see answerSources in conversation.js)
function buildSourceList(sources) {
    const list = document.createElement('ul');
    sources.forEach(source => {
        const item = document.createElement('li');
        const link = document.createElement('a');
        link.href = source;
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        link.textContent = source;
        item.appendChild(link);
        list.appendChild(item);
    });
    return list;
}

// Create an expandable bubble with the sources of an answer, a list of URLs
function createSourcesBubble(sources) {
    const sourcesBubble = document.createElement('div');
    sourcesBubble.classList.add('sources-bubble');

    const header = document.createElement('div');
    header.classList.add('sources-header');
    header.textContent = 'Sources ';
    const expandIcon = document.createElement('span');
    expandIcon.classList.add('expand-icon');
    expandIcon.textContent = '+';
    header.appendChild(expandIcon);

    const content = document.createElement('div');
    content.classList.add('sources-content', 'hidden');
    content.appendChild(buildSourceList(sources));

    sourcesBubble.appendChild(header);
    sourcesBubble.appendChild(content);

    sourcesBubble.querySelector('.sources-header').addEventListener('click', () => {
        sourcesBubble.querySelector('.sources-content').classList.toggle('hidden');
        sourcesBubble.querySelector('.expand-icon').textContent = sourcesBubble.querySelector('.sources-content').classList.contains('hidden') ? '+' : '-';
    });
    return sourcesBubble;
}

// Fetch available models and populate the select dropdown
async function populateModelSelect() {
    try {
        const response = await XWikiAiAPI.getModels();
        const models = response.data;
        modelsById = new Map(models.map(model => [model.id, model]));
        modelSelect.innerHTML = '';
        models.forEach(model => {
            const option = document.createElement('option');
            option.value = model.id;
            option.text = model.name;
            modelSelect.appendChild(option);
        });
        // Set the selected model to the user's stored setting or the first option
        const storedModel = userSettings.model;
        if (storedModel && models.some(model => model.id === storedModel)) {
            modelSelect.value = storedModel;
        } else {
            modelSelect.selectedIndex = 0;
            userSettings.model = modelSelect.value;
        }
    } catch (error) {
        console.error('Failed to fetch models:', error);
    }
}

// Initialize the chat widget and toggle button
async function initializeChatWidget() {
    chatWidget = createChatWidget();
    toggleChatButton = createToggleChatButton();

    // Get references to the dynamically created elements
    chatHistory = document.getElementById('chat-history');
    chatStatus = document.getElementById('chat-status');
    chatInput = document.getElementById('chat-input');
    sendButton = document.getElementById('send-button');
    stopButton = document.getElementById('stop-button');
    modelSelect = document.getElementById('model-select');
    temperatureInput = document.getElementById('temperature-input');
    streamCheckbox = document.getElementById('stream-checkbox');
    settingsContainer = document.querySelector('.settings-container');
    settingsToggle = document.getElementById('settings-toggle');
    newConvButton = document.getElementById('new-conv');
    const resizeHandle = document.getElementById('resize-handle');
    resizeHandle.addEventListener('mousedown', initResize);
    document.addEventListener('mousemove', resize);
    document.addEventListener('mouseup', stopResize);

    // Populate the model select dropdown
    await populateModelSelect();

    // Load user settings from local storage
    loadUserSettings();

    // Update user settings when changed
    modelSelect.addEventListener('change', updateUserSettings);
    temperatureInput.addEventListener('input', updateUserSettings);
    streamCheckbox.addEventListener('change', updateUserSettings);

    // Add event listeners
    newConvButton.addEventListener('click', startNewConversation);
    sendButton.addEventListener('click', sendMessage);
    chatInput.addEventListener('keydown', handleChatInputKeydown);
    toggleChatButton.addEventListener('click', toggleChatWidget);
    chatInput.addEventListener('focus', handleChatInputFocus);
    chatInput.addEventListener('blur', handleChatInputBlur);
    settingsToggle.addEventListener('click', toggleSettings);

    // Load last conversation from local storage
    loadLastConversation();
}


function initResize(e) {
    isResizing = true;
    startX = e.clientX;
    startY = e.clientY;
    startWidth = parseInt(document.defaultView.getComputedStyle(chatWidget).width, 10);
    startHeight = parseInt(document.defaultView.getComputedStyle(chatWidget).height, 10);
    e.preventDefault();
}

function startResize(e) {
    isResizing = true;
    startX = e.clientX;
    startY = e.clientY;
    startWidth = parseInt(document.defaultView.getComputedStyle(chatWidget).width, 10);
    startHeight = parseInt(document.defaultView.getComputedStyle(chatWidget).height, 10);
    document.addEventListener('mousemove', resize);
    document.addEventListener('mouseup', stopResize);
    e.preventDefault();
}

function resize(e) {
    if (!isResizing) return;
    const width = startWidth - (e.clientX - startX);
    const height = startHeight - (e.clientY - startY);
    if (width > 300 && height > 400) {
        chatWidget.style.width = width + 'px';
        chatWidget.style.height = height + 'px';
    }
}

function stopResize() {
    isResizing = false;
}

// Handle new conversation
function startNewConversation() {
    // Clear the conversation history
    conversationHistory = [];
    omittedMessages = 0;
    conversationNotKeptReported = false;
    chatStatus.textContent = '';
    saveConversationHistory();

    // Clear the chat history
    chatHistory.innerHTML = '';
}

// Handle chat input keydown event
function handleChatInputKeydown(event) {
    if (event.key === 'Enter' && !event.shiftKey) {
        event.preventDefault();
        sendMessage();
    }
}

// Toggle the visibility of the chat widget. The style sheet hides the widget until it has the "open" class. Opening
// the widget moves the keyboard focus to its message field, so the user can type at once.
function toggleChatWidget() {
    const isOpen = chatWidget.classList.toggle('open');
    toggleChatButton.setAttribute('aria-expanded', String(isOpen));
    if (isOpen) {
        chatInput.focus();
    }
}

// Handle chat input focus event
function handleChatInputFocus() {
    chatWidget.classList.add('keyboard-open');
}

// Handle chat input blur event
function handleChatInputBlur() {
    chatWidget.classList.remove('keyboard-open');
}

// Change the state of the send and stop buttons
function changeBtnState(enabled) {
    sendButton.disabled = !enabled;
    stopButton.style.display = enabled ? 'none' : 'inline-block';
}

// Show the waiting animation
function showWaitingAnimation() {
    const waitingLine = document.createElement('div');
    waitingLine.classList.add('waiting-line');
    waitingLine.innerHTML = `
        <div class="dot dot1"></div>
        <div class="dot dot2"></div>
        <div class="dot dot3"></div>
    `;
    chatHistory.appendChild(waitingLine);
    chatHistory.scrollTop = chatHistory.scrollHeight;
}

// Remove the waiting animation
function removeWaitingAnimation() {
    const waitingLine = chatHistory.querySelector('.waiting-line');
    if (waitingLine) {
        waitingLine.remove();
    }
}

// Send a message to the assistant
function sendMessage() {
    const userMessage = chatInput.value.trim();
    if (userMessage === '') return;

    // Add user message to conversation history
    const question = { role: 'user', content: userMessage };
    conversationHistory.push(question);

    // Select the messages that fit into the context of the model, and tell the user when more are left out
    const selection = selectMessagesToSend();
    if (selection.omitted > omittedMessages) {
        displayNotice(translations.earlierMessagesLeftOut.replace('{0}', String(selection.omitted)));
    }
    omittedMessages = selection.omitted;

    // Display user message in the chat history
    displayUserMessage(userMessage);

    // Clear the chat input
    chatInput.value = '';

    // Create a new abort controller for the request
    abortController = new AbortController();
    const signal = abortController.signal;

    // Create a new request with the messages that fit into the context of the model
    const request = new ChatCompletionRequest(
        modelSelect.value,
        readTemperatureInput(),
        selection.messages,
        streamCheckbox.checked
    );

    // Display the assistant message container in the chat history
    const modelName = modelSelect.options[modelSelect.selectedIndex].text;
    const assistantMessageElement = displayAssistantMessage('', modelName, 0);

    // Show the waiting animation
    showWaitingAnimation();

    // Send the request to the API
    if (request.stream) {
        handleStreamingRequest(request, signal, assistantMessageElement, question, modelName);
    } else {
        handleNonStreamingRequest(request, signal, assistantMessageElement, question, modelName);
    }

    // Disable the send button and show the stop button
    changeBtnState(false);

    // Add event listener to the stop button
    stopButton.addEventListener('click', stopRequest);
}

// Select the latest messages of the conversation that fit into the context size of the selected model, with
// conversation.js of the chat WebJar, as the messages of a request. A page that loads the widget without that script
// gets the whole conversation sent, whatever the context size of the model.
function selectMessagesToSend() {
    if (llmConversation === null) {
        if (!missingConversationScriptReported) {
            console.warn('The chat widget sends the whole conversation with every question, whatever the context '
                + 'size of the model: load conversation.js of the chat WebJar before chatWidget.js.');
            missingConversationScriptReported = true;
        }
        // The role and the content only: the chat completion API refuses other properties, such as the display
        // properties of an answer stored by a page that loads that script.
        return { messages: conversationHistory.map(({ role, content }) => ({ role, content })), omitted: 0 };
    }
    const model = modelsById.get(modelSelect.value);
    const budget = llmConversation.conversationBudget(model ? model.context_length : null);
    const selection = llmConversation.fitConversation(conversationHistory, budget,
        searchResultsKeeping.keeps(modelSelect.value));
    return { messages: llmConversation.toRequestMessages(selection.messages), omitted: selection.omitted };
}

// Store the question of the user with the message the server sent to the model for it, when the server returned it
// (the search results of a model that keeps them in the conversation): it is given back with the following questions,
// so that the conversation only grows at its end. Whether it returned one tells whether the model keeps them.
function storeSentQuestion(question, model, sentUserMessage) {
    if (llmConversation === null) {
        return;
    }
    searchResultsKeeping.learn(model, sentUserMessage);
    const index = conversationHistory.indexOf(question);
    if (sentUserMessage && index >= 0) {
        conversationHistory[index] = llmConversation.userMessage(question.content, sentUserMessage);
    }
}

// The answer to store in the conversation and to show: without the sources the server put in front of it, which are
// shown apart and which the model would otherwise get again with the following questions, and with its display
// properties, if given (see answerMessage in conversation.js).
function answerToStore(content, sourcesText, display) {
    return llmConversation === null ? { role: 'assistant', content }
        : llmConversation.answerMessage(content, sourcesText, display);
}

// The sources of an answer to show: the pages of the search results sent to the model (context of the answer).
function sourcesOf(context) {
    return llmConversation === null ? [] : llmConversation.answerSources(context);
}

// Show the sources of an answer, a list of URLs, in front of the answer, unless there are none.
function displaySources(sources, assistantMessageElement) {
    if (sources.length > 0) {
        assistantMessageElement.parentElement.insertBefore(createSourcesBubble(sources), assistantMessageElement);
    }
}

// Handle streaming request
function handleStreamingRequest(request, signal, assistantMessageElement, question, modelName) {
    // The content of all chunks, and the text the server put in front of the answer, given by the first chunk: null
    // until the first chunk arrives.
    let received = '';
    let sourcesText = null;
    let sources = [];
    const startTime = new Date().getTime();
    let updateTimer;

    const assistantInfoElement = assistantMessageElement.previousElementSibling;
    updateTimer = setInterval(() => {
        updateResponseTime(startTime, assistantInfoElement, modelName);
    }, 100);

    XWikiAiAPI.getCompletions(request, messageChunk => {
        if (messageChunk.choices.length > 0 && messageChunk.choices[0].delta.content !== null) {
            const delta = messageChunk.choices[0].delta;
            if (sourcesText === null) {
                // The first chunk has the search results and the text the server put in front of the answer, and, for
                // a model that keeps the search results in the conversation, the question as the server sent it.
                storeSentQuestion(question, request.model, delta.sent_user_message);
                sourcesText = delta.sources_text ?? '';
                sources = sourcesOf(delta.context);
                displaySources(sources, assistantMessageElement);
            }
            received += delta.content;
            const answer = answerToStore(received, sourcesText).content;
            assistantMessageElement.innerHTML = DOMPurify.sanitize(marked.parse(answer), CHAT_SANITIZE_OPTIONS);

            removeWaitingAnimation();
        }
    }, signal)
    .then((usageData) => {
        const responseTime = endTimer(startTime);
        clearInterval(updateTimer);
        displayAnswerInfo(assistantInfoElement, modelName, responseTime, usageData);

        const answer = answerToStore(received, sourcesText, { sources, model: modelName, responseTime });
        if (answer.content !== '') {
            conversationHistory.push(answer);
            saveConversationHistory();
        }
    })
    .catch(error => {
        handleRequestError(error, updateTimer);
    })
    .finally(() => {
        changeBtnState(true);
    });
}

// Build "Assistant (model)" followed by a plain and/or an emphasized suffix as DOM nodes; the model name is
// wiki-authored text and must never be interpreted as markup.
function assistantLabelContent(modelName, textSuffix, emSuffix) {
    const fragment = document.createDocumentFragment();
    const strong = document.createElement('strong');
    strong.textContent = `Assistant (${modelName})`;
    fragment.appendChild(strong);
    if (textSuffix) {
        fragment.appendChild(document.createTextNode(textSuffix));
    }
    if (emSuffix) {
        const em = document.createElement('em');
        em.textContent = emSuffix;
        fragment.appendChild(em);
    }
    return fragment;
}

// Show the model and the response time of a received answer in its label, with the token usage when the server
// gave it.
function displayAnswerInfo(assistantLabel, modelName, responseTime, usageData) {
    assistantLabel.replaceChildren(assistantLabelContent(modelName, '', ` - ΔT ${responseTime.toFixed(1)}s `));
    if (!usageData) {
        return;
    }

    const usageSpan = document.createElement('span');
    usageSpan.classList.add('usage');
    usageSpan.innerHTML = '<em> - tokens<span class="usage-info">(&#128202;)</span></em>';
    assistantLabel.appendChild(usageSpan);

    const usageInfo = document.createElement('div');
    usageInfo.classList.add('usage-info-box');
    [
        ['Prompt tokens', usageData.prompt_tokens],
        ['Completion tokens', usageData.completion_tokens],
        ['Total tokens', usageData.total_tokens]
    ].forEach(([label, count]) => {
        const line = document.createElement('p');
        line.textContent = `${label}: ${count}`;
        usageInfo.appendChild(line);
    });
    usageSpan.appendChild(usageInfo);
}


// Handle non-streaming request
function handleNonStreamingRequest(request, signal, assistantMessageElement, question, modelName) {
    const startTime = new Date().getTime();

    XWikiAiAPI.getCompletions(request, null, signal)
        .then(response => {
            storeSentQuestion(question, request.model, response.choices[0].message.sent_user_message);
            handleNonStreamingResponse(response, endTimer(startTime), assistantMessageElement, modelName);
        })
        .catch(error => {
            handleRequestError(error);
        })
        .finally(() => {
            changeBtnState(true);
        });
}

// Handle non-streaming response
function handleNonStreamingResponse(response, responseTime, assistantMessageElement, modelName) {
    const message = response.choices[0].message;
    console.debug('LLM memory before response:', message.memory);

    // The label of the answer, taken before the sources are put between it and the answer.
    const assistantInfoElement = assistantMessageElement.previousElementSibling;
    displayAnswerInfo(assistantInfoElement, modelName, responseTime, response.usage);

    const sources = sourcesOf(message.context);
    displaySources(sources, assistantMessageElement);
    const answer = answerToStore(message.content, message.sources_text, { sources, model: modelName, responseTime });
    assistantMessageElement.innerHTML = DOMPurify.sanitize(marked.parse(answer.content), CHAT_SANITIZE_OPTIONS);

    conversationHistory.push(answer);
    chatHistory.scrollTop = chatHistory.scrollHeight;
    removeWaitingAnimation();
    saveConversationHistory();
}

function endTimer(startTime) {
    const endTime = new Date().getTime();
    const responseTime = (endTime - startTime) / 1000;
    return responseTime;
}

// Handle request error
function handleRequestError(error, updateTimer) {
    if (error.name === 'AbortError') {
        console.log('Request aborted');
    } else {
        console.error('Failed to get chat completions:', error);
        displayErrorMessage('An error occurred: ' + error.message);
    }
    removeWaitingAnimation();
    clearInterval(updateTimer);
}

// Stop the current request
function stopRequest() {
    if (abortController) {
        console.log('Aborting request...');
        abortController.abort();
        abortController = null;
        removeWaitingAnimation();
        changeBtnState(true);
    }
}

// Display user message in the chat history
function displayUserMessage(message) {
    const messageElement = document.createElement('div');
    messageElement.classList.add('user-message');

    const userLabel = document.createElement('div');
    userLabel.classList.add('msg-info');
    userLabel.textContent = 'User:';

    const userMessageContent = document.createElement('div');
    userMessageContent.classList.add('message-content');
    userMessageContent.textContent = message;

    messageElement.appendChild(userLabel);
    messageElement.appendChild(userMessageContent);

    chatHistory.appendChild(messageElement);
    chatHistory.scrollTop = chatHistory.scrollHeight;
}

// Display assistant message in the chat history
function displayAssistantMessage(message, modelName = '', responseTime = null) {
    const messageElement = document.createElement('div');
    messageElement.classList.add('assistant');

    const assistantLabel = document.createElement('div');
    assistantLabel.classList.add('msg-info');

    if (modelName && responseTime !== null) {
        assistantLabel.replaceChildren(assistantLabelContent(modelName, '', ` - ΔT ${responseTime.toFixed(1)}s:`));
    } else {
        assistantLabel.innerHTML = '<strong>Assistant:</strong>';
    }

    const assistantMessageContent = document.createElement('div');
    assistantMessageContent.classList.add('message-text');
    assistantMessageContent.innerHTML = DOMPurify.sanitize(marked.parse(message), CHAT_SANITIZE_OPTIONS);

    messageElement.appendChild(assistantLabel);
    messageElement.appendChild(assistantMessageContent);

    chatHistory.appendChild(messageElement);
    chatHistory.scrollTop = chatHistory.scrollHeight;

    return assistantMessageContent;
}



// Update the response time in the assistant label
function updateResponseTime(startTime, assistantInfoElement, modelName) {
    assistantInfoElement.replaceChildren(
        assistantLabelContent(modelName, ` - ΔT ${endTimer(startTime).toFixed(1)}s:`, ''));
}

// Display error message in the chat history
function displayErrorMessage(message) {
    const messageElement = document.createElement('div');
    messageElement.classList.add('error-message');
    messageElement.textContent = message;

    chatHistory.appendChild(messageElement);
    chatHistory.scrollTop = chatHistory.scrollHeight;
}

// Display a notice about the conversation in the conversation, and announce it to assistive technologies through
// the status message of the widget, an element that exists from the start: only changes of a live region are
// announced.
function displayNotice(message) {
    const noticeElement = document.createElement('div');
    noticeElement.classList.add('notice-message');
    noticeElement.textContent = message;
    chatHistory.appendChild(noticeElement);
    chatHistory.scrollTop = chatHistory.scrollHeight;
    chatStatus.textContent = message;
}

// Read the temperature box: an empty box means "not set" (null), otherwise the entered number
function readTemperatureInput() {
    return temperatureInput.value === '' ? null : parseFloat(temperatureInput.value);
}

// Update user settings
function updateUserSettings() {
    userSettings.model = modelSelect.value;
    userSettings.temperature = readTemperatureInput();
    userSettings.stream = streamCheckbox.checked;
    saveUserSettings();
}

// Save user settings to local storage
function saveUserSettings() {
    localStorage.setItem('userSettings', JSON.stringify(userSettings));
}

// Load user settings from local storage
function loadUserSettings() {
    const storedSettings = localStorage.getItem('userSettings');
    if (storedSettings) {
        userSettings = JSON.parse(storedSettings);
        // Unversioned settings were written by a widget that stored 0 as its temperature default rather than
        // as a user choice, so that value cannot be trusted: reset it to "not set" once and remember it.
        if (userSettings.version === undefined) {
            userSettings.temperature = null;
            userSettings.version = 2;
            saveUserSettings();
        }
        modelSelect.value = userSettings.model;
        // An empty string clears the box, which displays the "default" placeholder
        temperatureInput.value = userSettings.temperature ?? '';
        streamCheckbox.checked = userSettings.stream;

        // Apply the collapsed state to the settings section
        const settingsWrapper = document.querySelector('.settings-wrapper');
        if (userSettings.settingsCollapsed) {
            settingsWrapper.classList.add('collapsed');
        } else {
            settingsWrapper.classList.remove('collapsed');
        }
    }
}


// Save conversation history to local storage, which keeps a few megabytes per site: a conversation that no longer
// fits is kept in the page only, and the user is told.
function saveConversationHistory() {
    if (conversationHistory.length === 0) {
        localStorage.removeItem('conversationHistory');
        return;
    }
    try {
        localStorage.setItem('conversationHistory', JSON.stringify(conversationHistory));
    } catch (error) {
        if (error.name !== 'QuotaExceededError') {
            throw error;
        }
        // The conversation stored before lacks the latest messages: remove it rather than show it incomplete later.
        localStorage.removeItem('conversationHistory');
        if (!conversationNotKeptReported) {
            console.warn('The browser cannot store the conversation:', error);
            displayNotice(translations.conversationNotKept);
            conversationNotKeptReported = true;
        }
    }
}

// Load last conversation from local storage
function loadLastConversation() {
    const storedConversation = localStorage.getItem('conversationHistory');
    if (storedConversation) {
        conversationHistory = JSON.parse(storedConversation);
        conversationHistory.forEach(message => {
            if (message.role === 'user') {
                displayUserMessage(message.content);
            } else if (message.role === 'assistant') {
                // Answers stored by earlier versions have no display properties: plain label, no sources.
                const display = message.display ?? {};
                const assistantMessageElement = displayAssistantMessage(message.content);
                if (display.model && Number.isFinite(display.responseTime)) {
                    displayAnswerInfo(assistantMessageElement.previousElementSibling, display.model,
                        display.responseTime, null);
                }
                displaySources(display.sources ?? [], assistantMessageElement);
            }
        });
}
}

// Toggle settings visibility
function toggleSettings() {
    const settingsWrapper = document.querySelector('.settings-wrapper');
    settingsWrapper.classList.toggle('collapsed');
    userSettings.settingsCollapsed = settingsWrapper.classList.contains('collapsed');
    saveUserSettings();
}


// Call the initialization function when the DOM content is loaded
document.addEventListener('DOMContentLoaded', initializeChatWidget);
