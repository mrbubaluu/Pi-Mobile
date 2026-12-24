import { createHash, randomBytes } from 'node:crypto';

const maxUploads = 3;
const maxUploadBytes = 800 * 1024;
const maxPreviewBytes = 5 * 1024 * 1024;
const budget = 48 * 1024 * 1024;
const ttl = 5 * 60 * 1000;
const formats = new Set(['image/jpeg','image/png','image/webp','image/gif']);
export const imagePath = /^\/v1\/images\/([A-Za-z0-9_-]{24})$/;

function decode(block, limit) {
  if (block?.type !== 'image' || !formats.has(block.mimeType) || typeof block.data !== 'string' ||
      block.data.length > Math.ceil(limit / 3) * 4) return;
  const bytes = Buffer.from(block.data, 'base64');
  if (bytes.length > limit || bytes.toString('base64') !== block.data) return;
  const starts = hex => bytes.subarray(0, hex.length / 2).toString('hex') === hex;
  const valid = {
    'image/jpeg': () => starts('ffd8ff'),
    'image/png': () => starts('89504e470d0a1a0a'),
    'image/gif': () => /^GIF8[79]a$/.test(bytes.toString('ascii', 0, 6)),
    'image/webp': () => starts('52494646') && bytes.toString('ascii', 8, 12) === 'WEBP'
  };
  if (valid[block.mimeType]()) return bytes;
}

export function promptImages(images) {
  if (images === undefined) return [];
  if (!Array.isArray(images) || images.length > maxUploads) throw Error('Puedes enviar hasta tres imágenes por mensaje');
  return images.map(image => {
    if (!decode(image, maxUploadBytes)) throw Error('Imagen no válida o demasiado grande (máximo 800 KiB)');
    return {type:'image', mimeType:image.mimeType, data:image.data};
  });
}

// Only Pi content blocks are published. This store never reads a path supplied
// by a message or proxies a URL; downloads additionally require a paired token.
export class ImagePreviews {
  #items = new Map();
  #digests = new Map();
  #bytes = 0;
  #remove(id, item) {
    this.#items.delete(id);
    this.#digests.delete(item.digest);
    this.#bytes -= item.bytes.length;
  }
  prune(now = Date.now()) {
    for (const [id,item] of this.#items) {
      if (item.expires > now) break;
      this.#remove(id,item);
    }
  }
  save(block) {
    const bytes = decode(block, maxPreviewBytes);
    if (!bytes) return;
    const now = Date.now();
    this.prune(now);
    const mime = block.mimeType;
    const digest = createHash('sha256').update(mime).update(bytes).digest('hex');
    const existing = this.#digests.get(digest);
    if (existing) return `/v1/images/${existing}`;
    while (this.#bytes + bytes.length > budget || this.#items.size >= 256) {
      this.#remove(...this.#items.entries().next().value);
    }
    const id = randomBytes(18).toString('base64url');
    this.#items.set(id,{mime,bytes,digest,expires:now+ttl});
    this.#digests.set(digest,id);
    this.#bytes += bytes.length;
    return `/v1/images/${id}`;
  }
  get(id, now = Date.now()) {
    const item = this.#items.get(id);
    if (!item) return;
    if (item.expires <= now) { this.#remove(id,item); return; }
    return item;
  }
}
