import http from 'k6/http';
import { check } from 'k6';

export const options = {
  iterations: 1,
  vus: 1,
};

const BASE_URL = __ENV.TARGET_URL || 'http://localhost:8080';
const TARGET_COUNT = parseInt(__ENV.TARGET_COUNT || '30', 10);

const TIER_BYTES = [
  500 * 1024,
  1000 * 1024,
  1500 * 1024,
];

function generateDiagramPayload(targetBytes) {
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

  let payload = { nodes, edges };
  let jsonStr = JSON.stringify(payload);
  const maxBytes = 2 * 1024 * 1024 - 32768;

  while (jsonStr.length > maxBytes && nodes.length > 5) {
    nodes.pop();
    if (edges.length > 0) {
      edges.pop();
    }
    payload = { nodes, edges };
    jsonStr = JSON.stringify(payload);
  }

  return payload;
}

function authenticate() {
  const jsonHeaders = { 'Content-Type': 'application/json' };
  const credentials = JSON.stringify({
    email: 'etag-bench@example.com',
    password: 'Password123!',
  });

  const loginFirst = http.post(`${BASE_URL}/api/v1/auth/login`, credentials, { headers: jsonHeaders });
  if (loginFirst.status === 200) {
    return loginFirst.json('accessToken');
  }

  const registerRes = http.post(
    `${BASE_URL}/api/v1/auth/register`,
    JSON.stringify({
      username: 'etagbench',
      email: 'etag-bench@example.com',
      password: 'Password123!',
    }),
    { headers: jsonHeaders }
  );
  if (registerRes.status !== 201 && registerRes.status !== 409) {
    throw new Error(`Register failed (${registerRes.status}): ${registerRes.body}`);
  }

  const loginRes = http.post(`${BASE_URL}/api/v1/auth/login`, credentials, { headers: jsonHeaders });
  if (loginRes.status === 200) {
    return loginRes.json('accessToken');
  }

  throw new Error(`Authentication failed (register=${registerRes.status}, login=${loginRes.status})`);
}

export default function () {
  console.log(`Seeding ETag benchmark dataset on ${BASE_URL} (target=${TARGET_COUNT} diagrams)...`);

  const token = authenticate();
  check(token, { 'seed authentication succeeded': (t) => Boolean(t) });

  const authHeaders = {
    Authorization: `Bearer ${token}`,
    'Content-Type': 'application/json',
  };

  const listRes = http.get(`${BASE_URL}/api/v1/diagrams?page=0&size=100`, { headers: authHeaders });
  if (listRes.status !== 200) {
    throw new Error(`Failed to list existing diagrams: ${listRes.status} ${listRes.body}`);
  }

  const existingTotal = listRes.json('totalElements') || 0;
  console.log(`Existing diagrams in account: ${existingTotal}`);
  if (existingTotal >= TARGET_COUNT) {
    console.log(`Already have ${existingTotal} diagrams (>= ${TARGET_COUNT}). Skipping seed.`);
    return;
  }

  // Pre-build the 3 payload tiers once so seeding 30 large diagrams finishes quickly.
  const tierPayloads = TIER_BYTES.map((bytes) => generateDiagramPayload(bytes));
  const toCreate = TARGET_COUNT - existingTotal;

  for (let i = 0; i < toCreate; i++) {
    const globalIdx = existingTotal + i;
    const tier = globalIdx % 3;
    const title = `ETag Bench ${globalIdx + 1} [T${tier}]`;
    const diagramType = globalIdx % 2 === 0 ? 'UML' : 'ERD';

    const createRes = http.post(
      `${BASE_URL}/api/v1/diagrams`,
      JSON.stringify({ title, diagramType }),
      { headers: authHeaders }
    );
    if (createRes.status !== 201) {
      throw new Error(`Failed to create diagram ${globalIdx + 1}: ${createRes.status} ${createRes.body}`);
    }

    const diagramId = createRes.json('id');
    const version = createRes.json('version');

    const updateRes = http.put(
      `${BASE_URL}/api/v1/diagrams/${diagramId}`,
      JSON.stringify({
        title,
        diagramType,
        version,
        data: tierPayloads[tier],
        isPublic: false,
      }),
      { headers: authHeaders }
    );
    if (updateRes.status !== 200) {
      throw new Error(`Failed to populate diagram ${diagramId}: ${updateRes.status} ${updateRes.body}`);
    }

    if ((i + 1) % 10 === 0 || i === toCreate - 1) {
      console.log(`Seeded ${i + 1}/${toCreate} diagrams...`);
    }
  }

  console.log('ETag benchmark data seeding completed.');
}
