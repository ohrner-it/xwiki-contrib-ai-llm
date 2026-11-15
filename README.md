# LLM AI Application

> [!WARNING]
> This branch contains a prototypical, AI-generated implementation that has not been reviewed by a human yet. It
> is currently being tested. This note will be removed once the changes have proven to work in practice and have
> been reviewed.

## Included fixes and features

This branch combines the following feature branches (`features/LLMAI-<number>-...`) on top of `main`:

| Issue | Type | Change |
|-------|------|--------|
| [LLMAI-118](https://jira.xwiki.org/browse/LLMAI-118) | Bug | The chat button works on the first click after the page has loaded |
| [LLMAI-119](https://jira.xwiki.org/browse/LLMAI-119) | Improvement | A *Test* button per AI server checks its URL prefix and token |
| [LLMAI-128](https://jira.xwiki.org/browse/LLMAI-128) | Bug | The chat icon no longer appears on the print view, e.g. for *Export page as PDF* |
| [LLMAI-171](https://jira.xwiki.org/browse/LLMAI-171) | Bug | Hybrid search merges keyword and semantic results by reciprocal rank fusion |
| [LLMAI-172](https://jira.xwiki.org/browse/LLMAI-172) | Bug | The keyword search leaves out stop words |
| [LLMAI-174](https://jira.xwiki.org/browse/LLMAI-174) | Improvement | Configurable minimum score for the semantic search (RAG filter and REST search) |
| [LLMAI-176](https://jira.xwiki.org/browse/LLMAI-176) | Improvement | The indexed text is the rendered page text (simplified Markdown) instead of raw wiki syntax |
| [LLMAI-179](https://jira.xwiki.org/browse/LLMAI-179) | Improvement | Reasoning effort for reasoning models |
| [LLMAI-192](https://jira.xwiki.org/browse/LLMAI-192) | Improvement | The MCP tool `query_documents` explains how to recognize weak matches |
| [LLMAI-229](https://jira.xwiki.org/browse/LLMAI-229) | Improvement | Extensions can provide chunking methods for collections |
| [LLMAI-230](https://jira.xwiki.org/browse/LLMAI-230) | New Feature | Chunking method *Sections*: chunks follow the page structure and start with the page hierarchy and headings |
| [LLMAI-231](https://jira.xwiki.org/browse/LLMAI-231) | Bug | AI server URL prefixes work with or without a final slash |
| [LLMAI-232](https://jira.xwiki.org/browse/LLMAI-232) | Improvement | Code and configuration objects (skin extensions, UI extensions, ...) are no longer indexed |
| [LLMAI-233](https://jira.xwiki.org/browse/LLMAI-233) | Improvement | Search results and RAG context contain each page once, in the language of the request |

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
