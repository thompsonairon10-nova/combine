import test from 'node:test';
import assert from 'node:assert/strict';
import { selectAdbDevice } from '../nova-phone-debug.mjs';

test('select only an authorized Android device', () => {
  const a = { serial: 'a', state: 'device' };
  const b = { serial: 'b', state: 'device' };
  const locked = { serial: 'locked', state: 'unauthorized' };
  assert.equal(selectAdbDevice([a, locked]).device.serial, 'a');
  assert.equal(selectAdbDevice([locked]).ok, false);
  assert.equal(selectAdbDevice([a, b]).ok, false);
  assert.equal(selectAdbDevice([a, b], 'b').device.serial, 'b');
  assert.equal(selectAdbDevice([a, locked], 'locked').ok, false);
});
