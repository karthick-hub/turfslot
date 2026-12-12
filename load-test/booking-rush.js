// k6 load test: "10 AM sale rush" on ONE slot.
//
//   docker compose up --build        (in another terminal)
//   k6 run load-test/booking-rush.js
//
// setup() creates an owner, a turf, one slot and 200 players.
// Then 200 virtual users fire "hold this slot" at the same moment.
// PASS = exactly 1 success (201) and every other request gets 409. Anything else is a bug.

import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const PLAYERS = 200;
const JSON_HDR = { 'Content-Type': 'application/json' };

const wins = new Counter('booking_wins');
const conflicts = new Counter('booking_conflicts');
const unexpected = new Counter('booking_unexpected');

export const options = {
  scenarios: {
    rush: { executor: 'per-vu-iterations', vus: PLAYERS, iterations: 1, maxDuration: '60s' },
  },
  thresholds: {
    booking_wins: ['count==1'],
    booking_unexpected: ['count==0'],
    http_req_duration: ['p(95)<1000'],
  },
};

function register(role, i) {
  const phone = String(6000000000 + Math.floor(Math.random() * 3999999999));
  const res = http.post(`${BASE}/api/auth/register`,
    JSON.stringify({ name: `${role}${i}`, phone, password: 'password123', role }), { headers: JSON_HDR });
  return res.json('accessToken');
}

export function setup() {
  const owner = register('TURF_OWNER', 0);
  const auth = { headers: { ...JSON_HDR, Authorization: `Bearer ${owner}` } };
  const turf = http.post(`${BASE}/api/turfs`,
    JSON.stringify({ name: 'Rush Arena', location: 'Coimbatore', basePricePerHour: 1200 }), auth).json('id');
  const date = new Date(Date.now() + 7 * 864e5).toISOString().slice(0, 10);
  const slot = http.post(`${BASE}/api/turfs/${turf}/slots`,
    JSON.stringify({ date, startTime: '19:00', endTime: '20:00' }), auth).json('id');
  const tokens = [];
  for (let i = 0; i < PLAYERS; i++) tokens.push(register('PLAYER', i));
  return { slot, tokens };
}

export default function (data) {
  const token = data.tokens[__VU - 1];
  const res = http.post(`${BASE}/api/bookings`,
    JSON.stringify({ slotId: data.slot, minPlayers: 10, maxPlayers: 12 }),
    { headers: { ...JSON_HDR, Authorization: `Bearer ${token}` } });
  if (res.status === 201) wins.add(1);
  else if (res.status === 409) conflicts.add(1);
  else unexpected.add(1);
  check(res, { 'is 201 or 409': (r) => r.status === 201 || r.status === 409 });
}
