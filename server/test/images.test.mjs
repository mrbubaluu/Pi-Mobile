import { test } from 'node:test';
import { strict as assert } from 'node:assert';
import { ImagePreviews, imagePath, promptImages } from '../images.mjs';
import { Timeline } from '../timeline.mjs';

const pixel = {type:'image', mimeType:'image/png',
  data:'iVBORw0KGgoAAAANSUhEUgAAAAwAAAAICAIAAABChommAAAAEUlEQVR4nGMIaNhAEDGMKgIAIgWQAWA5IBkAAAAASUVORK5CYII='};

test('prompt images are validated, bounded and forwarded as Pi image blocks', () => {
  assert.deepEqual(promptImages(undefined), []);
  assert.deepEqual(promptImages([{...pixel, extra:'discard'}]), [pixel]);
  for (const images of [null, [null], [{...pixel, mimeType:'image/svg+xml'}], [{...pixel, mimeType:'image/jpeg'}],
    [{...pixel, data:pixel.data+'!'}], [{...pixel, data:pixel.data.repeat(15000)}], Array(4).fill(pixel)]) {
    assert.throws(() => promptImages(images), /im[aá]gen/i);
  }
});

test('timeline sends private image references, not data; positive lookups stop at expiry', () => {
  const previews = new ImagePreviews();
  const timeline = new Timeline(() => {}, block => previews.save(block));
  timeline.message({role:'user',content:[{type:'text',text:'Mira'},pixel]});
  timeline.message({role:'assistant',content:[pixel]});
  timeline.message({role:'toolResult',toolCallId:'tool-id',content:[pixel]});
  const {rows} = timeline.page();
  assert.equal(rows.length,3);
  const [path] = rows[0].images;
  assert.ok(rows.every(row => row.images[0] === path));
  assert.ok(!JSON.stringify(rows).includes(pixel.data));
  const [,id] = imagePath.exec(path);
  const item = previews.get(id);
  assert.equal(item.mime,pixel.mimeType);
  assert.equal(item.bytes.toString('base64'),pixel.data);
  assert.ok(previews.get(id,item.expires - 1));
  assert.equal(previews.get(id,item.expires),undefined);
  assert.notEqual(previews.save(pixel),path);
});
