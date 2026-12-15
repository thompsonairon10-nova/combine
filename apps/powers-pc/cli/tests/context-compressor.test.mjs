import test from 'node:test';
import assert from 'node:assert/strict';
import { compressToolHistory } from '../nova-context-compressor.mjs';

test('older tool receipts are compacted without altering history or recent output', () => {
  const receipt = 'TOOL_RESULT (verify):\n' + JSON.stringify({ok:false,exitCode:1,error:'failure',output:'x'.repeat(9000)});
  const original = [{role:'user',content:receipt},{role:'user',content:'Keep this request'},
    ...Array.from({length:6},()=>({role:'tool',content:'y'.repeat(9000),tool_call_id:'call'}))];
  const compressed = compressToolHistory(original);
  const summary = JSON.parse(compressed[0].content.split('\n').slice(1).join('\n'));
  assert.equal(summary.contextCompressed,true);
  assert.equal(summary.exitCode,1);
  assert.equal(summary.error,'failure');
  assert.ok(compressed[0].content.length < receipt.length);
  assert.equal(original[0].content,receipt);
  assert.equal(compressed[1],original[1]);
  assert.equal(compressed.at(-1),original.at(-1));
});
test('ordinary user text is never compressed', () => {
  const messages=[{role:'user',content:'x'.repeat(9000)},{role:'assistant',content:'done'}];
  assert.equal(compressToolHistory(messages,{keepRecent:1}),messages);
});
