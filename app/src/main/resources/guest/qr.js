// Small QR encoder for the "Invite friends" sheet: byte mode, error correction L, versions 1–5
// (up to 106 bytes, plenty for http://<address>:8080/). Written here so the page needs no library.

const DATA = [0, 19, 34, 55, 80, 108]; // data codewords per version
const ECC = [0, 7, 10, 15, 20, 26]; // error-correction codewords (one block)

const EXP = [], LOG = [];
for (let i = 0, x = 1; i < 255; i++) {
  EXP[i] = x;
  LOG[x] = i;
  x = (x << 1) ^ (x & 128 ? 0x11d : 0);
}
const mul = (a, b) => (a && b ? EXP[(LOG[a] + LOG[b]) % 255] : 0);

function errorCorrection(data, n) {
  let gen = [1];
  for (let i = 0; i < n; i++) {
    const next = new Array(gen.length + 1).fill(0);
    gen.forEach((c, j) => { next[j] ^= c; next[j + 1] ^= mul(c, EXP[i]); });
    gen = next;
  }
  const rem = [...data, ...new Array(n).fill(0)];
  for (let i = 0; i < data.length; i++) {
    const f = rem[i];
    if (f) gen.forEach((c, j) => { rem[i + j] ^= mul(c, f); });
  }
  return rem.slice(data.length);
}

/** Rows of booleans, true = dark. */
export function qrMatrix(text) {
  const bytes = [...new TextEncoder().encode(text)];
  const v = DATA.findIndex((d, i) => i > 0 && d >= bytes.length + 2);
  if (v < 0) throw new RangeError("too long for this QR encoder");
  const bits = [];
  const put = (x, n) => { for (let i = n - 1; i >= 0; i--) bits.push((x >> i) & 1); };
  put(4, 4);
  put(bytes.length, 8);
  for (const b of bytes) put(b, 8);
  put(0, Math.min(4, DATA[v] * 8 - bits.length));
  while (bits.length % 8) bits.push(0);
  const data = [];
  for (let i = 0; i < bits.length; i += 8) data.push(parseInt(bits.slice(i, i + 8).join(""), 2));
  for (let pad = 0xec; data.length < DATA[v]; pad ^= 0xec ^ 0x11) data.push(pad);
  const words = [...data, ...errorCorrection(data, ECC[v])];

  const size = 17 + 4 * v;
  const m = Array.from({ length: size }, () => new Array(size).fill(null)); // null = free for data
  const set = (x, y, d) => { if (x >= 0 && y >= 0 && x < size && y < size) m[y][x] = !!d; };
  for (const [cx, cy] of [[3, 3], [size - 4, 3], [3, size - 4]]) {
    for (let y = -4; y <= 4; y++) for (let x = -4; x <= 4; x++) {
      const r = Math.max(Math.abs(x), Math.abs(y));
      set(cx + x, cy + y, r !== 2 && r !== 4);
    }
  }
  if (v > 1) {
    const c = 4 * v + 10;
    for (let y = -2; y <= 2; y++) for (let x = -2; x <= 2; x++) set(c + x, c + y, Math.max(Math.abs(x), Math.abs(y)) !== 1);
  }
  for (let i = 8; i < size - 8; i++) { set(i, 6, i % 2 === 0); set(6, i, i % 2 === 0); }
  const format = 0x77c4; // level L, mask 0
  const f = (i) => (format >> i) & 1;
  for (let i = 0; i < 6; i++) set(8, i, f(i));
  set(8, 7, f(6)); set(8, 8, f(7)); set(7, 8, f(8));
  for (let i = 9; i < 15; i++) set(14 - i, 8, f(i));
  for (let i = 0; i < 8; i++) set(size - 1 - i, 8, f(i));
  for (let i = 8; i < 15; i++) set(8, size - 15 + i, f(i));
  set(8, size - 8, 1);

  let k = 0;
  for (let right = size - 1; right > 0; right -= 2) {
    if (right === 6) right = 5; // skip the timing column
    const up = ((right + 1) & 2) === 0;
    for (let n = 0; n < size; n++) for (let j = 0; j < 2; j++) {
      const x = right - j, y = up ? size - 1 - n : n;
      if (m[y][x] !== null) continue;
      const bit = k < words.length * 8 ? (words[k >> 3] >> (7 - (k & 7))) & 1 : 0;
      k++;
      m[y][x] = !!bit !== ((x + y) % 2 === 0);
    }
  }
  return m;
}

/** An SVG path for the dark squares, one unit per square. */
export function qrPath(m) {
  let d = "";
  m.forEach((row, y) => row.forEach((on, x) => { if (on) d += `M${x} ${y}h1v1h-1z`; }));
  return d;
}
