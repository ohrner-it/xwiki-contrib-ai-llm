# LLM AI Application

> [!WARNING]
> This branch contains a prototypical, AI-generated implementation that has not been reviewed by a human yet. It
> is currently being tested. This note will be removed once the changes have proven to work in practice and have
> been reviewed.

## Included fixes and features

This branch combines the following feature branches (`features/LLMAI-<number>-...`) on top of `main` (LLMAI-TBD: no issue
yet):

| Issue | Type | Change |
|-------|------|--------|
| [LLMAI-119](https://jira.xwiki.org/browse/LLMAI-119) | Improvement | A *Test* button per AI server checks its URL prefix and token |
| [LLMAI-172](https://jira.xwiki.org/browse/LLMAI-172) | Bug | The keyword search leaves out stop words |
| [LLMAI-174](https://jira.xwiki.org/browse/LLMAI-174) | Improvement | Configurable minimum score for the semantic search (RAG filter and REST search) |
| [LLMAI-176](https://jira.xwiki.org/browse/LLMAI-176) | Improvement | The indexed text is the rendered page text (simplified Markdown) instead of raw wiki syntax |
| [LLMAI-179](https://jira.xwiki.org/browse/LLMAI-179) | Improvement | Reasoning effort for reasoning models |
| [LLMAI-192](https://jira.xwiki.org/browse/LLMAI-192) | Improvement | The MCP tool `query_documents` explains how to recognize weak matches |
| [LLMAI-207](https://jira.xwiki.org/browse/LLMAI-207) | Bug | The space picker of the MCP configuration lists every space, also at the top level of a wiki with pinned pages |
| [LLMAI-229](https://jira.xwiki.org/browse/LLMAI-229) | Improvement | Extensions can provide chunking methods for collections |
| [LLMAI-230](https://jira.xwiki.org/browse/LLMAI-230) | New Feature | Chunking method *Sections*: chunks follow the page structure and start with the page hierarchy and headings |
| [LLMAI-232](https://jira.xwiki.org/browse/LLMAI-232) | Improvement | Code and configuration objects (skin extensions, UI extensions, ...) are no longer indexed |
| [LLMAI-233](https://jira.xwiki.org/browse/LLMAI-233) | Improvement | Search results and RAG context contain each page once, in the language of the request |
| [LLMAI-242](https://jira.xwiki.org/browse/LLMAI-242) | New Feature | Trace of the context search: a *Test the search* form on the model page and a search trace under each chat answer |
| [LLMAI-244](https://jira.xwiki.org/browse/LLMAI-244) | New Feature | Delegated MCP access: a separate MCP endpoint acts as an AI user, limited to the rights of the requesting user (extension *MCP Server - Delegated Access*, configured in `xwiki.properties`) |
| [LLMAI-246](https://jira.xwiki.org/browse/LLMAI-246) | Improvement | The context search limits count pages, neighbouring chunks of a page are joined without their overlap, and the length of the search results can be limited |
| [LLMAI-247](https://jira.xwiki.org/browse/LLMAI-247) | Improvement | The search results of the context search are sent with the question in the last user message, as documents; the context prompt is one system message, the same for every question of a conversation, so AI servers can reuse the conversation (prefix caching) |
| [LLMAI-248](https://jira.xwiki.org/browse/LLMAI-248) | Improvement | Optionally, the model rewrites the question for the context search: a follow-up question is searched with its subject, a message about several things once for each, and a message that needs no information is not searched; the rewriting instruction can be configured and tried in *Test the search* |
| [LLMAI-249](https://jira.xwiki.org/browse/LLMAI-249) | Bug | The chat page sends as much of the conversation as fits into the context size of the model instead of about 2000 words, and no longer stops sending questions once that limit is reached |
| [LLMAI-250](https://jira.xwiki.org/browse/LLMAI-250) | Improvement | The chat widget sends only as much of the conversation as fits into the context size of the model, leaving out the oldest messages in a block, and tells the user |
| [LLMAI-251](https://jira.xwiki.org/browse/LLMAI-251) | Bug | The MCP tool `get_tree` finds a top-level space by its bare name, even when a page of the same name in the default space may not be viewed |
| [LLMAI-252](https://jira.xwiki.org/browse/LLMAI-252) | Improvement | Optionally, the search results stay in the conversation: XWiki returns the question as sent with its documents (`sent_user_message`), and the chat widget and the chat page give it back with the following questions, so AI servers with prefix caching can reuse the whole previous request; passages already in the conversation are not sent again. The chat widget and the chat page keep the answers without the sources XWiki puts in front of them (`sources_text`) |
| [LLMAI-256](https://jira.xwiki.org/browse/LLMAI-256) | Bug | The chat page no longer sometimes loads without its prompt menu and labels (*Script error for llm-translation*) |
| [LLMAI-258](https://jira.xwiki.org/browse/LLMAI-258) | Bug | Streamed answers no longer fail when the answer or a found page contains the text `data: `, and characters whose bytes are split between two reads of the stream, e.g. umlauts, are decoded correctly |
| [LLMAI-259](https://jira.xwiki.org/browse/LLMAI-259) | Improvement | Opening the chat widget moves the keyboard focus to its message field |
| LLMAI-TBD | Task | *Add functional, page and JavaScript unit tests*: functional tests (Docker), page tests and JavaScript unit tests |
| LLMAI-TBD | Improvement | *Restrict which users may use the MCP server*: the MCP configuration can refuse administrators and allow or refuse groups |

The LLM project aims to integrate artificial intelligence in the form of Large Language Models (LLMs)
into the XWiki platform.
You can find more details about the general plan in the
[design documentation](https://design.xwiki.org/xwiki/bin/view/Proposal/X-AI/).

* Project Lead: Ludovic Dubost 
* [Documentation & Download](https://extensions.xwiki.org/xwiki/bin/view/Extension/LLM/) 
* [Issue Tracker](https://jira.xwiki.org/browse/LLMAI)
* Communication: [Forum](https://forum.xwiki.org/), [Chat](https://dev.xwiki.org/xwiki/bin/view/Community/Chat)
* [Development Practices](https://dev.xwiki.org/) 

* Minimal XWiki version supported: XWiki 17.4.0
* License: LGPL 2.1+
* Translations: N/A 
* Sonar Dashboard: N/A 
* Continuous Integration Status: [![Build Status](https://ci.xwiki.org/job/XWiki%20Contrib/job/ai-llm/job/main/badge/icon)](https://ci.xwiki.org/job/XWiki%20Contrib/job/ai-llm/job/main/)
