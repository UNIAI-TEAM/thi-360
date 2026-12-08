import {strict as assert} from 'node:assert';
import test from 'node:test';
import {namesButton} from './spoken-role.mjs';

test('Escape announces the trigger, not the identically named dialog being left', () => {
  const title = 'Xuất CSV';
  assert(namesButton("Speaking ['Xuất CSV', 'nút']", title));
  assert(namesButton("Speaking ['Xuất CSV button']", title));
  assert(!namesButton("Speaking ['leaving dialog Xuất CSV']", title));
  assert(!namesButton("Speaking ['Xuất CSV hộp thoại', 'Tạo tệp riêng nút']", title));
  assert(!namesButton("Focus moved to Xuất CSV button", title));
});
