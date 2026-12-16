import http from 'k6/http';
import { check, sleep } from 'k6';
import { SharedArray } from 'k6/data';

// Treat 200, 304, 409 (Before stale version), and 412 (After stale If-Match) as expected responses.
http.setResponseCallback(http.expectedStatuses(200, 304, 409, 412));

const isQuick = __ENV.QUICK === 'true';
const isAfter = (__ENV.MODE || 'after') === 'after';
const BASE_URL = __ENV.TARGET_URL || 'http://localhost:8080';

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  stages: isQuick
    ? [
        { duration: '5s', target: 5 },
        { duration: '15s', target: 10 },
        { duration: '5s', target: 0 },
      ]
    : [
        { duration: '30s', target: 10 },
        { duration: '30s', target: 50 },
        { duration: '1m', target: 50 },
        { duration: '30s', target: 100 },
        { duration: '1m', target: 100 },
        { duration: '30s', target: 0 },
      ],
  thresholds: {
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
  },
};

function buildTierPayloadJson(targetBytes) {
  const nodes = [];
  const edges = [];
  const attrSample = [
    'id: UUID PRIMARY_KEY NOT_NULL',
    'createdAt: TIMESTAMP_WITH_TIME_ZONE',
    'updatedAt: TIMESTAMP_WITH_TIME_ZONE',
    'tenantId: VARCHAR(64) INDEXED',
    'metadataPayload: JSONB NOT_NULL',
    'version: INTEGER DEFAULT_1',
    'status: ENUM("ACTIVE", "SUSPENDED", "PENDING")',
  ];
  const methodSample = [
    'validateAggregateInvariants(): Boolean',
    'calculateMemoryFootprint(): Long',
    'serializeToClaimCheckStorage(): StorageKey',
    'verifyOptimisticLock(expectedVersion: Int): Void',
  ];

  const bytesPerNode = 820;
  const nodeCount = Math.max(5, Math.floor(targetBytes / bytesPerNode));

  for (let i = 0; i < nodeCount; i++) {
    nodes.push({
      id: `node-${i}`,
      label: `Entity_${i}_ArchitectureComponent_WithHeavyMetadata_${i}`,
      type: i % 2 === 0 ? 'UML_CLASS' : 'ERD_TABLE',
      position: { x: (i % 20) * 180, y: Math.floor(i / 20) * 120 },
      data: {
        attributes: attrSample,
        methods: methodSample,
        description: `Benchmark entity node index ${i} simulating realistic diagram payload footprint.`,
      },
    });
    if (i > 0) {
      edges.push({
        id: `edge-${i}`,
        source: `node-${i - 1}`,
        target: `node-${i}`,
        label: i % 3 === 0 ? 'oneToMany' : 'dependsOn',
      });
    }
  }

  let jsonStr = JSON.stringify({ nodes, edges });
  const maxBytes = 2 * 1024 * 1024 - 32768;
  while (jsonStr.length > maxBytes && nodes.length > 5) {
    nodes.pop();
    if (edges.length > 0) {
      edges.pop();
    }
    jsonStr = JSON.stringify({ nodes, edges });
  }
  return jsonStr;
}

const PAYLOAD_JSON_BY_TIER = new SharedArray('diagramPayloads', () => [
  buildTierPayloadJson(500 * 1024),
  buildTierPayloadJson(1000 * 1024),
  buildTierPayloadJson(1500 * 1024),
]);

function parseTier(title, fallbackIndex) {
  const match = title && title.match(/\[T([0-2])\]/);
  return match ? parseInt(match[1], 10) : fallbackIndex % 3;
}

export function setup() {
  const loginRes = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({
      email: 'etag-bench@example.com',
      password: 'Password123!',
    }),
    { headers: { 'Content-Type': 'application/json' } }
  );

  if (loginRes.status !== 200) {
    throw new Error(`Setup login failed (${loginRes.status}): ${loginRes.body}`);
  }

  const token = loginRes.json('accessToken');
  const listRes = http.get(`${BASE_URL}/api/v1/diagrams?page=0&size=100`, {
    headers: { Authorization: `Bearer ${token}` },
  });

  if (listRes.status !== 200) {
    throw new Error(`Setup diagram listing failed (${listRes.status}): ${listRes.body}`);
  }

  const content = listRes.json('content') || [];
  if (content.length === 0) {
    throw new Error('No diagrams found for benchmark! Run seed-data.js first.');
  }

  const diagrams = content.map((item, idx) => ({
    id: item.id,
    title: item.title,
    diagramType: item.diagramType,
    version: item.version,
    tier: parseTier(item.title, idx),
  }));

  console.log(`Loaded ${diagrams.length} diagrams (mode=${isAfter ? 'after' : 'before'}, quick=${isQuick}).`);
  return { token, diagrams };
}

// Per-VU client cache simulating browser/editor conditional request state.
const vuEtags = {};
const vuVersions = {};

export default function (data) {
  const d = data.diagrams[Math.floor(Math.random() * data.diagrams.length)];

  if (Math.random() < 0.9) {
    const headers = { Authorization: `Bearer ${data.token}` };
    if (vuEtags[d.id]) {
      headers['If-None-Match'] = vuEtags[d.id];
    }

    const res = http.get(`${BASE_URL}/api/v1/diagrams/${d.id}`, {
      headers,
      tags: { name: 'diagram_get' },
    });

    if (res.status === 200) {
      const etag = res.headers['ETag'] || res.headers['Etag'];
      if (etag) {
        vuEtags[d.id] = etag;
        const m = etag.match(/^(?:W\/)?"v(\d+)"$/);
        if (m) {
          vuVersions[d.id] = parseInt(m[1], 10);
        }
      } else if (res.body) {
        const m = res.body.match(/,"version":(\d+),"isPublic":/);
        if (m) {
          vuVersions[d.id] = parseInt(m[1], 10);
        }
      }
    }

    check(res, {
      'GET status 200/304': (r) => r.status === 200 || r.status === 304,
    });
  } else {
    const ver = vuVersions[d.id] || d.version;
    const headers = {
      Authorization: `Bearer ${data.token}`,
      'Content-Type': 'application/json',
    };

    const dataJson = PAYLOAD_JSON_BY_TIER[d.tier];
    let body;
    if (isAfter) {
      headers['If-Match'] = `"v${ver}"`;
      body = `{"title":${JSON.stringify(d.title)},"diagramType":"${d.diagramType}","data":${dataJson},"isPublic":false}`;
    } else {
      body = `{"title":${JSON.stringify(d.title)},"diagramType":"${d.diagramType}","version":${ver},"data":${dataJson},"isPublic":false}`;
    }

    const res = http.put(`${BASE_URL}/api/v1/diagrams/${d.id}`, body, {
      headers,
      tags: { name: 'diagram_put' },
    });

    if (res.status === 200) {
      const nextVer = ver + 1;
      vuVersions[d.id] = nextVer;
      const etag = res.headers['ETag'] || res.headers['Etag'];
      if (etag) {
        vuEtags[d.id] = etag;
      }
    } else if (res.status === 409 || res.status === 412) {
      delete vuEtags[d.id];
      delete vuVersions[d.id];
    }

    check(res, {
      'PUT expected status': (r) =>
        isAfter ? r.status === 200 || r.status === 412 : r.status === 200 || r.status === 409,
    });
  }

  sleep(0.05);
}
