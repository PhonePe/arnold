import test from 'node:test';
import assert from 'node:assert/strict';
import { notificationBodyLines } from './notification-body.mjs';

test('replaces the leading change request key and keeps detail lines separate', () => {
  assert.deepEqual(
    notificationBodyLines('gitlab:22362:1\n11 comments posted\n\nTook 2m 5s'),
    ['!1', '11 comments posted', 'Took 2m 5s'],
  );
});

test('leaves bodies without a change request key unchanged', () => {
  assert.deepEqual(notificationBodyLines('Platform group\nNo issues found'), ['Platform group', 'No issues found']);
  assert.deepEqual(notificationBodyLines('Story generation failed: timeout'), ['Story generation failed: timeout']);
  assert.deepEqual(notificationBodyLines(null), []);
});
