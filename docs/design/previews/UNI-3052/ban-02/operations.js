// Use the overview's fixtures so the work queues and report totals reconcile.
(() => {
  const steps = ['Kiểm tra quyền làm bài', 'Phân công người chấm', 'Tra soát giao dịch', 'Đối chiếu đơn trùng', 'Kiểm tra giao dịch hoàn'];
  const cases = tasks.flatMap(([group, note, , ids], index) =>
    ids.map(id => ({ id, group, note, index })));
  tasks.forEach(([name], index) => $('#caseGroup').add(new Option(name, String(index))));

  function pager(prefix, unit, render) {
    const controls = $('#' + prefix + 'Pages');
    controls.className = 'ops-pages';
    let page = 0, pages = 1;
    const buttons = [-1, 1].map(direction => {
      const button = document.createElement('button');
      button.type = 'button';
      button.title = (direction < 0 ? 'Trang trước' : 'Trang sau') + ' · ' + unit;
      button.setAttribute('aria-label', button.title);
      button.textContent = direction < 0 ? '‹' : '›';
      button.onclick = () => { page += direction; render(); };
      controls.append(button);
      return button;
    });
    return (rows, reset = false) => {
      pages = Math.max(1, Math.ceil(rows.length / 5));
      page = reset ? 0 : Math.min(page, pages - 1);
      const start = page * 5, end = Math.min(start + 5, rows.length);
      $('#' + prefix + 'Count').textContent = rows.length ? (start + 1) + '–' + end + ' / ' + rows.length + ' ' + unit : '0 ' + unit;
      buttons[0].disabled = page === 0;
      buttons[1].disabled = page >= pages - 1;
      return rows.slice(start, end);
    };
  }
  const visibleCases = pager('case', 'hồ sơ', drawCases);
  function drawCases(reset) {
    const filter = $('#caseGroup').value;
    const rows = visibleCases(cases.filter(row => !filter || String(row.index) === filter), reset);
    $('#caseRows').innerHTML = rows.map(row => '<tr><td><button class="ops-link" data-case="' + row.id + '">' + row.id +
      '</button></td><td>' + row.group + '</td><td>' + steps[row.index] + '</td></tr>').join('') ||
      '<tr><td colspan="3">Không có hồ sơ đang chờ trong nhóm này.</td></tr>';
  }
  $('#caseRows').onclick = event => {
    const row = cases.find(item => item.id === event.target.closest('button')?.dataset.case);
    if (row) showDetail(row.id, '<p>' + row.group + '</p><div class="modalRow">' + row.note +
      '</div><div class="modalRow">Bước tiếp theo: ' + steps[row.index] + '</div>');
  };
  $('#caseGroup').addEventListener('change', () => drawCases(true));

  function groupedRates(slice) {
    const groups = new Map();
    exams.forEach(([, kind], index) => {
      const total = groups.get(kind) || { starts: 0, sent: 0 };
      slice.forEach(record => { total.starts += record.rows[index][0]; total.sent += record.rows[index][1]; });
      groups.set(kind, total);
    });
    return groups;
  }
  const signed = value => (value > 0 ? '+' : '') + value.toLocaleString('vi-VN', {maximumFractionDigits: 1});
  function drawRates() {
    const current = groupedRates(records.slice(-days));
    const previous = groupedRates(records.slice(-2 * days, -days));
    const rate = row => 100 * row.sent / row.starts;
    $('#rateRows').innerHTML = [...current].sort((a, b) => rate(a[1]) - rate(b[1])).map(([name, row]) => {
      const delta = rate(row) - rate(previous.get(name));
      return '<tr><td><b>' + name + '</b></td><td>' + N(row.sent) + ' / ' + N(row.starts) + '</td><td>' +
        pct(rate(row)) + '</td><td class="' + (delta < 0 ? 'decrease' : '') + '">' + signed(delta) + ' điểm %</td></tr>';
    }).join('');
  }
  const visibleDays = pager('cash', 'ngày', drawCash);
  function drawCash(reset) {
    const slice = records.slice(-days);
    const indexes = slice.map((_, i) => records.length - 1 - i);
    $('#cashRows').innerHTML = visibleDays(indexes, reset).map(index => {
      const row = records[index], delta = row.receipts - records[index-1].receipts;
      return '<tr><td>' + dd(dates[index]) + '</td><td>' + N(row.orders) + '</td><td>' + N(row.receipts) +
        ' đ</td><td class="' + (delta < 0 ? 'decrease' : '') + '">' + signed(delta) + ' đ</td></tr>';
    }).join('');
    $('#cashTotal').innerHTML = '<tr><th scope="row">Tổng ' + days + ' ngày</th><td>' + N(value('orders', slice)) +
      '</td><td>' + N(value('receipts', slice)) + ' đ</td><td>—</td></tr>';
  }
  $('#period').addEventListener('change', () => { drawRates(); drawCash(true); });
  drawCases(); drawRates(); drawCash();
})();
