# MRX Music Memory MCP Server

Zero-dependency Node.js stdio Model Context Protocol (MCP `2024-11-05`) server storing persistent entities, relations, observations, and architectural decisions in `memory-graph.jsonl`.

## Run & Test

```bash
node server.mjs
npm test
```

## Antigravity / MCP Configuration (`~/.gemini/config/mcp_config.json`)

```json
{
  "mcpServers": {
    "mrx-memory": {
      "command": "node",
      "args": ["C:\\Users\\USER\\mrx\\music\\release\\tools\\memory-mcp\\server.mjs"],
      "env": {
        "MRX_MEMORY_FILE": "C:\\Users\\USER\\mrx\\music\\release\\tools\\memory-mcp\\memory-graph.jsonl"
      },
      "disabled": false
    }
  }
}
```
