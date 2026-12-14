// UNI-3337 · bản mẫu. Một vị trí {x, y} (0..1) dùng chung cho mọi khung (D-8).
// Phép tính theo spec mục 6: mỗi trục có độ dư d = cỡ ảnh sau khi phủ − cỡ khung;
// kéo Δ px thì p = clamp(p − Δ/d, 0, 1) nếu d > 0, ngược lại giữ p.

const ICONS = {
  upload: '<path d="M12 15V3m0 0 4.5 4.5M12 3 7.5 7.5M4 15v4a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-4"/>',
  move: '<path d="M12 2v20M2 12h20M12 2 9 5m3-3 3 3M12 22l-3-3m3 3 3-3M2 12l3-3m-3 3 3 3M22 12l-3-3m3 3-3 3"/>',
  crop: '<path d="M6 2v14a2 2 0 0 0 2 2h14M18 22V8a2 2 0 0 0-2-2H2"/>',
  center: '<circle cx="12" cy="12" r="3"/><path d="M12 2v4M12 18v4M2 12h4M18 12h4"/>',
  x: '<path d="M18 6 6 18M6 6l12 12"/>',
  alert: '<circle cx="12" cy="12" r="10"/><path d="M12 8v4M12 16h.01"/>',
  info: '<circle cx="12" cy="12" r="10"/><path d="M12 16v-4M12 8h.01"/>',
  imageoff: '<path d="M2 2l20 20M10.4 5H19a2 2 0 0 1 2 2v8.6M21 21H5a2 2 0 0 1-2-2V5M8.5 8.5 3 14M14 14l-3-3"/>',
  check: '<path d="M20 6 9 17l-5-5"/>',
  clock: '<circle cx="12" cy="12" r="10"/><path d="M12 6v6l4 2"/>',
  back: '<path d="m15 18-6-6 6-6"/>',
  chev: '<path d="m9 18 6-6-6-6"/>',
  camera: '<path d="M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3Z"/><circle cx="12" cy="13" r="3"/>',
  photo: '<rect x="3" y="3" width="18" height="18" rx="2"/><circle cx="9" cy="9" r="2"/><path d="m21 15-3.1-3.1a2 2 0 0 0-2.8 0L6 21"/>',
  file: '<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6"/>',
  refresh: '<path d="M21 12a9 9 0 1 1-3-6.7L21 8M21 3v5h-5"/>',
};
function icon(name, cls = 'i') { return `<svg class="${cls}" viewBox="0 0 24 24" aria-hidden="true">${ICONS[name]}</svg>`; }
document.querySelectorAll('[data-icon]').forEach((el) => { el.outerHTML = icon(el.dataset.icon, el.className || 'i'); });

const clamp = (v) => Math.min(1, Math.max(0, v));
const pct = (v) => `${Math.round(v * 100)}%`;

/** Gắn hành vi kéo/thanh trượt cho một nhóm khung có chung một vị trí. */
// Độ dư dưới 1 px coi là 0 ở mọi lối nhập (kéo, phím, thanh trượt), để sai số làm tròn không làm nhảy vị trí.
const EPS = 1;
function bindFocus(root, start = { x: 0.5, y: 0.5 }, onChange, { disabled = false, lockLabel = 'Đang lưu vị trí ảnh.' } = {}) {
  const state = { ...start };
  const frames = [...root.querySelectorAll('[data-focus-frame]')];
  const sliders = { x: root.querySelector('[data-axis="x"]'), y: root.querySelector('[data-axis="y"]') };
  const outs = { x: root.querySelector('[data-out="x"]'), y: root.querySelector('[data-out="y"]') };

  function overflow(frame) {
    const img = frame.querySelector('img');
    const w = img.naturalWidth, h = img.naturalHeight;
    // Đo vùng vẽ ảnh thật (số lẻ), không dùng clientWidth/Height đã làm tròn.
    const box = img.getBoundingClientRect();
    const fw = box.width, fh = box.height;
    if (!w || !h || !fw || !fh) return { dx: 0, dy: 0 };
    const s = Math.max(fw / w, fh / h);
    const dx = w * s - fw, dy = h * s - fh;
    return { dx: dx < EPS ? 0 : dx, dy: dy < EPS ? 0 : dy };
  }
  function paint() {
    root.querySelectorAll('[data-focus-img]').forEach((img) => { img.style.objectPosition = `${state.x * 100}% ${state.y * 100}%`; });
    for (const axis of ['x', 'y']) {
      if (sliders[axis]) {
        sliders[axis].value = Math.round(state[axis] * 100);
        sliders[axis].style.setProperty('--p', pct(state[axis]));
        sliders[axis].setAttribute('aria-valuetext', `${axis === 'x' ? 'Ngang' : 'Dọc'} ${pct(state[axis])}`);
      }
      if (outs[axis]) outs[axis].textContent = pct(state[axis]);
    }
    onChange?.(state);
  }
  function axesWithOverflow() {
    let x = false, y = false;
    for (const f of frames) { const o = overflow(f); if (o.dx > 0) x = true; if (o.dy > 0) y = true; }
    return { x, y };
  }
  function layout() {
    const a = axesWithOverflow();
    root.querySelectorAll('[data-slider-row]').forEach((row) => { row.hidden = !a[row.dataset.sliderRow]; });
    const fit = root.querySelector('[data-fit-note]');
    if (fit) fit.hidden = a.x || a.y;
    const any = a.x || a.y;
    // Lời mời kéo và nhãn trợ năng theo từng khung: khung không dư thì không mời kéo (AC-10); đang lưu thì không mời gì.
    for (const f of frames) {
      const o = overflow(f), movable = !disabled && (o.dx > 0 || o.dy > 0);
      f.querySelectorAll('.drag-hint, .app-hint').forEach((el) => { el.hidden = !movable; });
      // Con trỏ và cử chỉ theo cùng điều kiện: khung không dời được thì không hiện bàn tay kéo và vẫn cho cuộn trang.
      f.style.cursor = movable ? '' : 'default';
      f.style.touchAction = movable ? 'none' : 'auto';
      const base = f.dataset.label;
      if (base) f.setAttribute('aria-label', base + (disabled ? '. ' + lockLabel : movable ? '. Kéo hoặc dùng phím mũi tên để dời ảnh.' : '. Ảnh vừa khung này.'));
      if (f.hasAttribute('tabindex') || f.dataset.label) { if (movable) f.setAttribute('tabindex', '0'); else f.setAttribute('tabindex', '-1'); }
    }
    // Mô tả của hộp thoại theo trạng thái.
    const desc = root.querySelector('[data-desc]');
    if (desc) desc.textContent = disabled ? desc.dataset.busy : any ? desc.dataset.move : desc.dataset.fit;
    // Không còn gì để dời thì Căn giữa cũng không cần.
    root.querySelectorAll('[data-center]').forEach((el) => { el.hidden = !any; });
    state.axes = a;
    paint();
  }
  for (const frame of frames) {
    if (disabled) continue; // Đang lưu: giữ nguyên vị trí đã gửi, không nhận kéo hay phím.
    let last = null;
    frame.addEventListener('pointerdown', (e) => {
      const o = overflow(frame);
      if (!(o.dx > 0 || o.dy > 0)) return; // khung vừa khít: không bắt con trỏ
      last = { x: e.clientX, y: e.clientY }; frame.setPointerCapture(e.pointerId); frame.classList.add('dragging');
    });
    frame.addEventListener('pointermove', (e) => {
      if (!last) return;
      const o = overflow(frame);
      if (o.dx > 0) state.x = clamp(state.x - (e.clientX - last.x) / o.dx);
      if (o.dy > 0) state.y = clamp(state.y - (e.clientY - last.y) / o.dy);
      last = { x: e.clientX, y: e.clientY };
      paint();
    });
    const end = () => { last = null; frame.classList.remove('dragging'); };
    frame.addEventListener('pointerup', end); frame.addEventListener('pointercancel', end);
    frame.addEventListener('keydown', (e) => {
      // Mũi tên dời ẢNH theo hướng mũi tên: mũi tên phải làm ảnh sang phải, tức x giảm.
      const step = e.shiftKey ? 0.1 : 0.01, o = overflow(frame);
      const map = { ArrowLeft: ['x', +step], ArrowRight: ['x', -step], ArrowUp: ['y', +step], ArrowDown: ['y', -step] };
      const m = map[e.key];
      if (!m) return;
      e.preventDefault();
      if ((m[0] === 'x' ? o.dx : o.dy) > 0) { state[m[0]] = clamp(state[m[0]] + m[1]); paint(); }
    });
  }
  if (!disabled) for (const axis of ['x', 'y']) sliders[axis]?.addEventListener('input', () => { state[axis] = sliders[axis].value / 100; paint(); });
  if (!disabled) root.querySelector('[data-center]')?.addEventListener('click', () => { state.x = 0.5; state.y = 0.5; paint(); });
  const imgs = [...root.querySelectorAll('img')];
  Promise.all(imgs.map((img) => (img.complete ? null : new Promise((r) => { img.onload = r; img.onerror = r; })))).then(layout);
  addEventListener('resize', layout);
  return state;
}

// Nút đang xử lý (aria-disabled) không nhận kích hoạt, như Button loading của packages/ui (button.tsx:105).
document.addEventListener('click', (e) => { const b = e.target.closest?.('[aria-disabled="true"]'); if (b) { e.preventDefault(); e.stopImmediatePropagation(); } }, true);

/** Chọn tình huống qua ?s=… hoặc ô chọn ở thanh bản mẫu. */
function scenes(render) {
  const select = document.querySelector('#scene');
  const fromUrl = new URLSearchParams(location.search).get('s');
  if (fromUrl && select) select.value = fromUrl;
  const go = () => { render(select ? select.value : fromUrl); };
  select?.addEventListener('change', () => { history.replaceState(null, '', `?s=${select.value}`); go(); });
  go();
}
