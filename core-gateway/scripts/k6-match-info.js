import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8089/core-gateway';
const MAX_MATCHES = Number(__ENV.MAX_MATCHES || 100);
const EXPECT_MATCHES = __ENV.EXPECT_MATCHES === 'true';
const VUS = EXPECT_MATCHES ? 1 : Number(__ENV.VUS || 1);
const ITERATIONS = EXPECT_MATCHES ? 1 : Number(__ENV.ITERATIONS || 1);
const REQUEST_TIMEOUT = __ENV.REQUEST_TIMEOUT || '15s';

if (!Number.isInteger(MAX_MATCHES) || MAX_MATCHES < 1 || MAX_MATCHES > 65535) {
    throw new Error('MAX_MATCHES must be an integer between 1 and 65535');
}
if (!Number.isSafeInteger(VUS) || VUS < 1) {
    throw new Error('VUS must be a positive safe integer');
}
if (!Number.isSafeInteger(ITERATIONS) || ITERATIONS < 1) {
    throw new Error('ITERATIONS must be a positive safe integer');
}

export const options = {
    discardResponseBodies: false,

    scenarios: {
        getMatchInfo: {
            executor: 'shared-iterations',
            vus: VUS,
            iterations: ITERATIONS,
            maxDuration: '2m',
        },
    },

    thresholds: {
        http_req_duration: ['p(95)<6000', 'p(99)<6000'],
        http_req_failed: ['rate<0.01'],
        checks: ['rate>0.99'],
    },
};

export default function () {
    const response = http.get(
        `${BASE_URL}/api/v1/me/matchinfo?maxMatches=${MAX_MATCHES}`,
        {
            headers: {
                Accept: 'application/json',
            },
            timeout: REQUEST_TIMEOUT,
        }
    );

    const statusOk = check(response, {
        'match info status is 200': (r) => r.status === 200,
    });

    if (!statusOk || !response.body) {
        return;
    }

    let matches;
    try {
        matches = response.json();
    } catch (error) {
        check(null, {
            'match info response is valid JSON': () => false,
        });
        return;
    }

    check(matches, {
        'match info response is an array': (body) => Array.isArray(body),
        'match count does not exceed maxMatches': (body) =>
            Array.isArray(body) && body.length <= MAX_MATCHES,
        'match info is non-empty when expected': (body) =>
            !EXPECT_MATCHES || (Array.isArray(body) && body.length > 0),
        'matches include identifiers': (body) =>
            Array.isArray(body) && body.every((match) =>
                typeof match.id === 'string' && match.id.length > 0
            ),
    });
}
