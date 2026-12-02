import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import readline from 'node:readline';

const SERVER = path.resolve(path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')), 'server.mjs');
const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mrx-memory-mcp-'));
const dbFile = path.join(tempDir, 'memory.jsonl');

function startClient() {
  const child = spawn(process.execPath, [SERVER], {
    env: { ...process.env, MRX_MEMORY_FILE: dbFile },
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  const pending = new Map();
  let nextId = 1;
  const rl = readline.createInterface({ input: child.stdout });
  rl.on('line', (line) => {
    const msg = JSON.parse(line);
    if (msg.id != null && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) reject(new Error(msg.error.message));
      else resolve(msg.result);
    }
  });
  function request(method, params = {}) {
    const id = nextId++;
    return new Promise((resolve, reject) => {
      pending.set(id, { resolve, reject });
      child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', id, method, params })}\n`);
    });
  }
  async function close() {
    child.stdin.end();
    await new Promise((resolve) => child.once('exit', resolve));
  }
  return { request, close };
}

const c1 = startClient();
const init = await c1.request('initialize', { clientInfo: { name: 'test', version: '1.0' } });
assert.equal(init.serverInfo.name, 'mrx-memory-mcp');

const tools = await c1.request('tools/list');
assert.ok(tools.tools.some((t) => t.name === 'memory_create_entities'));
assert.ok(tools.tools.some((t) => t.name === 'memory_record_decision'));

await c1.request('tools/call', {
  name: 'memory_create_entities',
  arguments: {
    entities: [
      { name: 'MRX Music', entityType: 'product', observations: ['Package com.mrx.music', 'Domain elfie-3harvard.com'] },
      { name: 'Poster Studio', entityType: 'feature', observations: ['1 to 5 song cards', 'PNG/JPG export'] },
    ],
  },
});
await c1.request('tools/call', {
  name: 'memory_create_relations',
  arguments: { relations: [{ from: 'MRX Music', relationType: 'includes', to: 'Poster Studio' }] },
});
await c1.request('tools/call', {
  name: 'memory_record_decision',
  arguments: {
    topic: 'Discord Links',
    decision: 'Leave Discord invite URL and Application ID empty until user creates new server and bot',
    phase: 'PHASE 13',
  },
});
await c1.close();

// Restart server to verify persistence across sessions.
const c2 = startClient();
const searchRes = await c2.request('tools/call', {
  name: 'memory_search',
  arguments: { query: 'Poster Studio' },
});
const payload = JSON.parse(searchRes.content[0].text);
assert.equal(payload.entities.length, 1);
assert.equal(payload.relations.length, 1);

const graphRes = await c2.request('tools/call', { name: 'memory_read_graph' });
const graph = JSON.parse(graphRes.content[0].text);
assert.equal(graph.decisions.length, 1);
assert.equal(graph.decisions[0].topic, 'Discord Links');
await c2.close();

fs.rmSync(tempDir, { recursive: true, force: true });
console.log('Memory MCP stdio persistence tests passed.');
