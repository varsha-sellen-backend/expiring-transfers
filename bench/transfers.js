// k6 benchmark: creating transfers and requesting downloads.
// Run: k6 run bench/transfers.js   (app on :8080, docker compose up for Postgres and MinIO)
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const JSON_HEADERS = { 'Content-Type': 'application/json' };

export const options = {
  scenarios: {
    create: {
      executor: 'constant-arrival-rate',
      exec: 'createTransfer',
      rate: Number(__ENV.CREATE_RPS || 200),
      timeUnit: '1s',
      duration: '60s',
      preAllocatedVUs: 50,
      maxVUs: 200,
    },
    download: {
      executor: 'constant-arrival-rate',
      exec: 'requestDownload',
      rate: Number(__ENV.DOWNLOAD_RPS || 400),
      timeUnit: '1s',
      duration: '60s',
      preAllocatedVUs: 50,
      maxVUs: 200,
    },
  },
  thresholds: {
    'http_req_failed{scenario:create}': ['rate<0.01'],
    'http_req_failed{scenario:download}': ['rate<0.01'],
    'http_req_duration{scenario:create}': ['p(95)<100'],
    'http_req_duration{scenario:download}': ['p(95)<50'],
  },
};

// One active transfer with no download limit, shared by the download scenario.
export function setup() {
  const created = http.post(`${BASE}/api/transfers`,
    JSON.stringify({ files: [{ name: 'bench.txt', sizeBytes: 5, contentType: 'text/plain' }] }),
    { headers: JSON_HEADERS }).json();
  const upload = created.uploads[0];
  http.put(upload.uploadUrl, 'hello');
  http.post(`${BASE}/api/transfers/${created.transferId}/files/${upload.fileId}/complete`, null,
    { headers: { 'X-Owner-Token': created.ownerToken } });
  return { shareToken: created.shareToken };
}

export function createTransfer() {
  const res = http.post(`${BASE}/api/transfers`,
    JSON.stringify({
      files: [
        { name: 'report.pdf', sizeBytes: 1048576, contentType: 'application/pdf' },
        { name: 'photo.jpg', sizeBytes: 524288, contentType: 'image/jpeg' },
      ],
    }),
    { headers: JSON_HEADERS });
  check(res, { 'created 201': (r) => r.status === 201 });
}

export function requestDownload(data) {
  const res = http.post(`${BASE}/api/downloads`, null, { headers: { 'X-Share-Token': data.shareToken } });
  check(res, { 'download 200': (r) => r.status === 200 });
}
