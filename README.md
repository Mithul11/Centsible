# Centsible

## Connect Claude Desktop (MCP)

Centsible can expose its finance tools (balances, transactions, budgets, EMIs, MAB, plans) as an
[MCP](https://modelcontextprotocol.io) server, so an MCP client such as Claude Desktop can answer questions about
your money. The server is optional and **off by default**.

### 1. Enable the server

Set the environment variable before starting the backend (see `.env.example`):

```bash
CENTSIBLE_MCP_ENABLED=true
```

This turns on `centsible.mcp.enabled`. The endpoint is then served over MCP streamable HTTP at
`http://localhost:8080/mcp`. When the flag is off, there is no `/mcp` endpoint and no MCP beans are created,
whatever `spring.ai.mcp.server.*` says.

### 2. Create a personal access token

In the web app, open **Settings → Tokens** (`/settings/tokens`) and create a token. Grant only the scopes the
client needs, for example `txn:read budget:read loan:read` for read-only questions. Add `plan:write` or
`txn:write` only if you want the client to *propose* plans, planned events or category changes. The token
(`cts_pat_...`) is shown once. Copy it into an environment variable and never paste it into a config file:

```bash
export CENTSIBLE_PAT=cts_pat_...
```

How `/mcp` handles authentication and access:

- `/mcp` accepts **personal access tokens only**. A request without a token gets `401`. A session JWT from the web
  app gets `403`.
- Each tool call runs for the token's user with exactly the token's scopes, under the agent name `mcp`. The
  scope checks and audit entries are the same as for the in-app agents. A tool whose scope the token lacks
  returns an error and is audited as `DENIED`. The user never comes from tool arguments.
- Write tools only create **PENDING proposals**. You approve or reject them in the app, and approving needs a
  signed-in session, never a PAT. No tool deletes data, moves money or manages tokens.
- Tool calls are limited to 60 per minute per user (`centsible.mcp.rate-limit.*`). The limiter fails closed:
  if Redis is unavailable, calls are rejected.
- You can revoke the token at any time in **Settings → Tokens**.

### 3. Configure Claude Desktop

Claude Desktop starts local (stdio) MCP servers, so use the `mcp-remote` bridge to reach the HTTP endpoint.
Edit `claude_desktop_config.json` (Settings → Developer → Edit Config):

```json
{
  "mcpServers": {
    "centsible": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://localhost:8080/mcp",
        "--header",
        "Authorization: Bearer ${CENTSIBLE_PAT}"
      ]
    }
  }
}
```

`mcp-remote` expands `${CENTSIBLE_PAT}` from its environment, so the token never appears in the file. Make
the variable visible to Claude Desktop: on Windows, run `setx CENTSIBLE_PAT cts_pat_...` once and then restart
Claude Desktop. On macOS or Linux, export it in the environment Claude Desktop is started from. Use `https://` for
anything other than localhost. After you restart Claude Desktop, the Centsible tools appear in its tools menu.
