#!/usr/bin/env node
/**
 * MRX Music Memory MCP Server (JSON-RPC 2.0 over stdio).
 *
 * Persists a knowledge graph of entities, relations, observations, and
 * timestamped engineering decisions in a local JSONL file (`MRX_MEMORY_FILE`).
 */
import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';

const MEMORY_PATH = process.env.MRX_MEMORY_FILE
  ? path.resolve(process.env.MRX_MEMORY_FILE)
  : path.resolve(path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')), 'memory-graph.jsonl');

function createEmptyStore() {
  return { entities: {}, relations: [], decisions: [] };
}

function loadStore(filePath = MEMORY_PATH) {
  const state = createEmptyStore();
  if (!fs.existsSync(filePath)) return state;
  const raw = fs.readFileSync(filePath, 'utf8');
  for (const line of raw.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    try {
      const item = JSON.parse(trimmed);
      if (item.kind === 'entity' && item.name) {
        state.entities[item.name] = {
          name: item.name,
          entityType: item.entityType || 'concept',
          observations: Array.from(new Set(item.observations || [])),
        };
      } else if (item.kind === 'relation' && item.from && item.to && item.relationType) {
        const exists = state.relations.some(
          (r) => r.from === item.from && r.to === item.to && r.relationType === item.relationType,
        );
        if (!exists) state.relations.push({ from: item.from, relationType: item.relationType, to: item.to });
      } else if (item.kind === 'decision' && item.topic) {
        state.decisions.push({
          id: item.id || `dec_${state.decisions.length + 1}`,
          topic: item.topic,
          decision: item.decision,
          rationale: item.rationale || '',
          phase: item.phase || '',
          recordedAt: item.recordedAt || new Date().toISOString(),
        });
      }
    } catch {
      // Skip malformed historical line safely instead of corrupting the store.
    }
  }
  return state;
}

function persistStore(state, filePath = MEMORY_PATH) {
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  const lines = [];
  for (const entity of Object.values(state.entities)) {
    lines.push(JSON.stringify({ kind: 'entity', ...entity }));
  }
  for (const relation of state.relations) {
    lines.push(JSON.stringify({ kind: 'relation', ...relation }));
  }
  for (const decision of state.decisions) {
    lines.push(JSON.stringify({ kind: 'decision', ...decision }));
  }
  const tmpPath = `${filePath}.${process.pid}.tmp`;
  fs.writeFileSync(tmpPath, `${lines.join('\n')}${lines.length ? '\n' : ''}`, 'utf8');
  fs.renameSync(tmpPath, filePath);
}

const TOOLS = [
  {
    name: 'memory_create_entities',
    description: 'Create or merge entities with observations in the MRX Music knowledge graph.',
    inputSchema: {
      type: 'object',
      properties: {
        entities: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              name: { type: 'string' },
              entityType: { type: 'string' },
              observations: { type: 'array', items: { type: 'string' } },
            },
            required: ['name', 'entityType'],
          },
        },
      },
      required: ['entities'],
    },
  },
  {
    name: 'memory_create_relations',
    description: 'Create directed relations between named entities.',
    inputSchema: {
      type: 'object',
      properties: {
        relations: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              from: { type: 'string' },
              relationType: { type: 'string' },
              to: { type: 'string' },
            },
            required: ['from', 'relationType', 'to'],
          },
        },
      },
      required: ['relations'],
    },
  },
  {
    name: 'memory_add_observations',
    description: 'Append observations to existing entities without duplicating identical lines.',
    inputSchema: {
      type: 'object',
      properties: {
        observations: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              entityName: { type: 'string' },
              contents: { type: 'array', items: { type: 'string' } },
            },
            required: ['entityName', 'contents'],
          },
        },
      },
      required: ['observations'],
    },
  },
  {
    name: 'memory_delete_entities',
    description: 'Delete named entities and any relations touching them.',
    inputSchema: {
      type: 'object',
      properties: {
        entityNames: { type: 'array', items: { type: 'string' } },
      },
      required: ['entityNames'],
    },
  },
  {
    name: 'memory_read_graph',
    description: 'Read all entities, relations, and engineering decisions.',
    inputSchema: { type: 'object', properties: {} },
  },
  {
    name: 'memory_search',
    description: 'Case-insensitive query across entities, observations, relations, and decisions.',
    inputSchema: {
      type: 'object',
      properties: {
        query: { type: 'string' },
      },
      required: ['query'],
    },
  },
  {
    name: 'memory_record_decision',
    description: 'Record a timestamped architectural or product decision in persistent memory.',
    inputSchema: {
      type: 'object',
      properties: {
        topic: { type: 'string' },
        decision: { type: 'string' },
        rationale: { type: 'string' },
        phase: { type: 'string' },
      },
      required: ['topic', 'decision'],
    },
  },
];

function handleToolCall(name, args = {}) {
  const state = loadStore();
  switch (name) {
    case 'memory_create_entities': {
      const list = Array.isArray(args.entities) ? args.entities : [];
      for (const item of list) {
        if (!item?.name) continue;
        const existing = state.entities[item.name];
        const merged = Array.from(new Set([...(existing?.observations || []), ...(item.observations || [])]));
        state.entities[item.name] = {
          name: item.name,
          entityType: item.entityType || existing?.entityType || 'concept',
          observations: merged,
        };
      }
      persistStore(state);
      return { createdOrUpdated: list.map((e) => e?.name).filter(Boolean) };
    }
    case 'memory_create_relations': {
      const list = Array.isArray(args.relations) ? args.relations : [];
      let added = 0;
      for (const rel of list) {
        if (!rel?.from || !rel?.to || !rel?.relationType) continue;
        const exists = state.relations.some(
          (r) => r.from === rel.from && r.to === rel.to && r.relationType === rel.relationType,
        );
        if (!exists) {
          state.relations.push({ from: rel.from, relationType: rel.relationType, to: rel.to });
          added += 1;
        }
      }
      persistStore(state);
      return { added };
    }
    case 'memory_add_observations': {
      const items = Array.isArray(args.observations) ? args.observations : [];
      const missing = [];
      for (const entry of items) {
        const target = state.entities[entry?.entityName];
        if (!target) {
          if (entry?.entityName) missing.push(entry.entityName);
          continue;
        }
        target.observations = Array.from(new Set([...target.observations, ...(entry.contents || [])]));
      }
      persistStore(state);
      return { updated: items.length - missing.length, missing };
    }
    case 'memory_delete_entities': {
      const names = new Set(Array.isArray(args.entityNames) ? args.entityNames : []);
      let removed = 0;
      for (const key of names) {
        if (state.entities[key]) {
          delete state.entities[key];
          removed += 1;
        }
      }
      state.relations = state.relations.filter((r) => !names.has(r.from) && !names.has(r.to));
      persistStore(state);
      return { removed };
    }
    case 'memory_read_graph':
      return {
        entities: Object.values(state.entities),
        relations: state.relations,
        decisions: state.decisions,
      };
    case 'memory_search': {
      const q = String(args.query || '').trim().toLowerCase();
      if (!q) return { entities: [], relations: [], decisions: [] };
      const entities = Object.values(state.entities).filter(
        (e) =>
          e.name.toLowerCase().includes(q) ||
          e.entityType.toLowerCase().includes(q) ||
          e.observations.some((o) => o.toLowerCase().includes(q)),
      );
      const matchedNames = new Set(entities.map((e) => e.name));
      const relations = state.relations.filter(
        (r) =>
          matchedNames.has(r.from) ||
          matchedNames.has(r.to) ||
          r.relationType.toLowerCase().includes(q),
      );
      const decisions = state.decisions.filter(
        (d) =>
          d.topic.toLowerCase().includes(q) ||
          d.decision.toLowerCase().includes(q) ||
          (d.rationale || '').toLowerCase().includes(q),
      );
      return { entities, relations, decisions };
    }
    case 'memory_record_decision': {
      const decision = {
        id: `dec_${state.decisions.length + 1}`,
        topic: String(args.topic || ''),
        decision: String(args.decision || ''),
        rationale: String(args.rationale || ''),
        phase: String(args.phase || ''),
        recordedAt: new Date().toISOString(),
      };
      state.decisions.push(decision);
      persistStore(state);
      return decision;
    }
    default:
      throw new Error(`Unknown tool: ${name}`);
  }
}

function sendResponse(id, result) {
  process.stdout.write(`${JSON.stringify({ jsonrpc: '2.0', id, result })}\n`);
}

function sendError(id, code, message) {
  process.stdout.write(`${JSON.stringify({ jsonrpc: '2.0', id, error: { code, message } })}\n`);
}

function handleMessage(msg) {
  if (!msg || typeof msg !== 'object') return;
  const { id, method, params } = msg;

  // Notifications have no id and expect no response.
  if (id === undefined || id === null) return;

  switch (method) {
    case 'initialize':
      return sendResponse(id, {
        protocolVersion: '2024-11-05',
        capabilities: { tools: {} },
        serverInfo: { name: 'mrx-memory-mcp', version: '1.0.0' },
      });
    case 'ping':
      return sendResponse(id, {});
    case 'tools/list':
      return sendResponse(id, { tools: TOOLS });
    case 'tools/call': {
      try {
        const result = handleToolCall(params?.name, params?.arguments);
        return sendResponse(id, {
          content: [{ type: 'text', text: JSON.stringify(result, null, 2) }],
        });
      } catch (err) {
        return sendResponse(id, {
          isError: true,
          content: [{ type: 'text', text: err instanceof Error ? err.message : String(err) }],
        });
      }
    }
    default:
      return sendError(id, -32601, `Method not found: ${method}`);
  }
}

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
rl.on('line', (line) => {
  const trimmed = line.trim();
  if (!trimmed || trimmed.startsWith('Content-Length:') || trimmed.startsWith('Content-Type:')) return;
  try {
    handleMessage(JSON.parse(trimmed));
  } catch (err) {
    sendError(null, -32700, `Parse error: ${err instanceof Error ? err.message : String(err)}`);
  }
});
