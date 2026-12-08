import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const fixtureUrl = new URL('./money.json', import.meta.url);
const sum = rows => rows.reduce((total, row) => total + row.vnd, 0);
const distinct = values => [...new Set(values)];
const idOf = row => row.id;
const sorted = ids => [...ids].sort();

export function registerMoneyChecks(money = JSON.parse(readFileSync(fixtureUrl))) {
  const {scenarios, windows, reports, cuts} = money;
  const localDay = new Intl.DateTimeFormat('sv-SE', {timeZone: money.zone});
  const day = instant => localDay.format(new Date(instant));
  const windowById = id => windows.find(w => w.id === id);

  test('AC-11: each local-day, as-of and platform selection reconciles detail rows, CSV and distinct paid buyers', () => {
    assert.deepEqual([money.version, money.currency, money.zone], [1, 'VND', 'Asia/Ho_Chi_Minh']);
    assert.deepEqual(windows.map(w => w.id), ['day1','day2','day3','days1-3','opened-on-app','M1','M2','09-day','original-day-at-M2','repeat-buyer','await-classification','classified']);
    assert.equal(distinct(windows.map(w => w.snapshotId)).length, windows.length);
    for (const w of windows) {
      const {orders, rows} = scenarios[w.scenario];
      const asOf = cuts[w.cut].asOf;
      const during = instant => instant && instant <= asOf && w.filter.from <= day(instant) && day(instant) <= w.filter.to;
      const eligible = orders.filter(o => o.platform === w.filter.platform);
      const belongs = row => eligible.some(o => o.id === row.orderId);
      const visible = rows.filter(row => belongs(row) && row.confirmedAt <= asOf);
      const payments = visible.filter(row => row.kind === 'PRIMARY');
      const purchased = eligible.filter(o => during(o.paid_at) && payments.some(r => r.orderId === o.id));
      const people = distinct(purchased.map(o => o.personId));
      const ledger = visible.filter(r => during(r.confirmedAt));
      assert.deepEqual(sorted(ledger.map(idOf)), sorted(w.rowIds), w.id + ' ledger row IDs');
      assert.deepEqual(sorted(purchased.map(idOf)), sorted(w.orderIds), w.id + ' paid_at order IDs');
      assert.deepEqual(sorted(people), sorted(w.personIds), w.id + ' distinct person IDs');
      for (const row of ledger) assert.ok(Number.isSafeInteger(row.vnd) && row.vnd > 0);
      const amount = kind => sum(ledger.filter(r => r.kind === kind));
      const primary = amount('PRIMARY'), excess = amount('EXCESS');
      const gross = primary + excess;
      const refund = amount('REFUND_PRIMARY') + amount('REFUND_EXCESS'), reversed = amount('REVERSAL');
      const netRefund = refund - reversed;
      assert.deepEqual(w.totals, {people: people.length, paidOrders: purchased.length, primary, excess, gross, refund, reversed, netRefund, net: gross - netRefund}, w.id);
      const csvLines = w.detailCsv.trimEnd().split('\r\n');
      assert.equal(csvLines.shift(), 'rowId,kind,vnd,netVnd,refundId,reverses,reasonCode,label');
      assert.deepEqual(sorted(csvLines), sorted(ledger.map(r =>
        [r.id, r.kind, r.vnd, r.kind.startsWith('REFUND_') ? -r.vnd : r.vnd,
          r.refundId, r.reverses, r.reasonCode, r.id === reports.csvLabel.rowId ? reports.csvLabel.cell : ''].join(','))), w.id + ' detail CSV');
      assert.equal(csvLines.reduce((total, line) => total + Number(line.split(',')[3]), 0), w.totals.net);
    }
    assert.deepEqual(['day1','day2','day3','days1-3','opened-on-app','M1','M2','09-day','repeat-buyer','classified'].map(id => windowById(id).totals.net),
      [120000,120000,-120000,120000,0,70000,120000,50000,200000,320000]);
  });

  test('AC-11: fulfillment, viewing platform, callback retries and free orders cannot create purchases', () => {
    const [order] = scenarios.threeDays.orders;
    assert.deepEqual([day(order.created_at), day(order.paid_at), day(order.fulfilled_at)], ['2026-11-30','2026-12-01','2026-12-02']);
    assert.deepEqual([order.id,order.paid_at,order.platform,order.openedOn], ['DH-2401','2026-12-01T16:59:00Z','WEB','ANDROID']);
    const [main,extra,refund] = scenarios.threeDays.rows;
    assert.deepEqual([main.paymentId, extra.paymentId, refund.paymentId], ['TT-2401','TT-2402','TT-2402']);
    assert.notEqual(day(refund.ticketClosedAt), day(refund.confirmedAt));
    assert.deepEqual(scenarios.threeDays.afterExcessRefund, {grantId:order.grantId,attemptId:'LT-2401',attemptsUsedBefore:1,attemptsUsedAfter:1,access:'RETAINED'});
    for (const dataset of [scenarios.repeatBuyer, scenarios.late]) {
      assert.ok(dataset.deliveryRowIds.length > distinct(dataset.deliveryRowIds).length);
      assert.deepEqual(sorted(distinct(dataset.deliveryRowIds)), sorted(dataset.rows.map(idOf)));
    }
    const {orders,rows,productBreakdown} = scenarios.repeatBuyer;
    assert.deepEqual(reports.freeOrders, orders.filter(o => o.state === 'FREE' && o.confirmedAt).map(idOf));
    assert.deepEqual(reports.pendingOrders, orders.filter(o => o.state === 'PENDING').map(idOf));
    assert.deepEqual([reports.freeOrders,reports.pendingOrders], [['DH-FREE'],['DH-WAIT']]);
    assert.ok(!rows.some(r => [...reports.freeOrders,...reports.pendingOrders].includes(r.orderId)));
    const bundle = orders.find(o => o.productId === 'BUNDLE-1');
    assert.equal(bundle.itemIds.length, 2);
    assert.deepEqual(productBreakdown, [{productId:bundle.productId, primaryVnd:sum(rows.filter(r => r.orderId === bundle.id && r.kind === 'PRIMARY'))}]);
  });

  test('AC-11: FAILED/PENDING waits for classification, REFUND books only excess and AUTO_EXCESS keeps the other primary', () => {
    const {lateNotices,rows} = scenarios.late;
    assert.deepEqual(lateNotices.map(n => n.initialState), ['FAILED/PENDING','FAILED/PENDING','FAILED/PENDING','AFTER_COUNTED']);
    const decisions = lateNotices.map(n => {
      const [r, ...duplicates] = rows.filter(r => r.paymentId === n.paymentId);
      assert.equal(duplicates.length, 0);
      if (n.initialState === 'FAILED/PENDING') assert.ok(day(r.confirmedAt) > day(n.bankReportedAt));
      else assert.equal(r.confirmedAt, n.bankReportedAt);
      if (['AUTO_EXCESS','AFTER_COUNTED'].includes(r.classification)) {
        assert.ok(rows.some(p => p.orderId === r.orderId && p.kind === 'PRIMARY' && p.paymentId !== r.paymentId && p.confirmedAt < r.confirmedAt));
      }
      return [r.paymentId,r.classification,r.kind];
    });
    assert.deepEqual(decisions, [['TT-A','ACCEPT','PRIMARY'],['TT-R','REFUND','EXCESS'],['TT-X2','AUTO_EXCESS','EXCESS'],['TT-I2','AFTER_COUNTED','EXCESS']]);
  });

  test('AC-8: concurrent actors and lost replies share one payout; independent approval uses the remaining limit', () => {
    const {paymentId,verifiedVnd,requests,settlements,denials} = money.refundDecisions;
    assert.deepEqual([paymentId,verifiedVnd], ['TT-CLAIM',120000]);
    assert.deepEqual(requests.map(r => [r.actor,r.ticketId,r.claimId,r.observed,r.outcome]), [
      ['A','HT-24','BASIS-1','CONCURRENT','LOST_RESPONSE'],['B','HT-25','BASIS-1','CONCURRENT','JOIN'],
      ['B','HT-25','BASIS-1','SUCCEEDED','REPLAY'],['A','HT-24','BASIS-2','SUPPLEMENT_APPROVED','NEW'],
    ]);
    assert.equal(distinct(requests.map(r => r.requestKey)).length, 4);
    assert.deepEqual(settlements.map(s => [s.decisionId,s.previousDecisionId ?? null,s.amount,s.remaining]), [['RD-1',null,30000,90000],['RD-2','RD-1',90000,0]]);
    assert.equal(distinct(settlements.map(s => s.payoutId)).length, 2);
    let remaining = verifiedVnd;
    for (const settlement of settlements) {
      remaining -= settlement.amount;
      assert.equal(settlement.remaining, remaining);
      const matching = requests.filter(r => r.claimId === settlement.claimId);
      assert.deepEqual(distinct(matching.map(r => r.decisionId)), [settlement.decisionId]);
      assert.deepEqual(distinct(matching.map(r => r.amount)), [settlement.amount]);
    }
    assert.deepEqual(denials.map(d => [d.reason,d.outcome]), [
      ['CHANGED_AMOUNT','REJECTED'],['CHANGED_BASIS','REJECTED'],['EXCEEDS_REMAINING','REJECTED'],['UNVERIFIED','REJECTED'],
      ['NO_REASON','REJECTED'],['NO_PERMISSION','FORBIDDEN'],['UNKNOWN','QUERY_ONLY'],['PROCESSING','QUERY_ONLY'],['REVERSED_09','QUERY_ONLY'],
    ]);
    assert.ok(denials.every(d => d.newPayouts === 0));
    const denial = reason => denials.find(d => d.reason === reason);
    assert.notEqual(denial('CHANGED_AMOUNT').requestedVnd, settlements[0].amount);
    assert.notEqual(denial('CHANGED_BASIS').input.claimId, settlements[0].claimId);
    assert.ok(denial('EXCEEDS_REMAINING').requestedVnd > settlements[0].remaining);
  });

  test('AC-13: reversal adds one row to M2 and links back to the unchanged refund in M1', () => {
    const [primary,refund,reversal] = scenarios.reversal.rows;
    assert.deepEqual([refund.kind,reversal.kind,reversal.reasonCode,reversal.requiresReview], ['REFUND_PRIMARY','REVERSAL','09',true]);
    assert.deepEqual([reversal.reverses,reversal.refundId,reversal.decisionId,reversal.paymentId,reversal.vnd],
      [refund.id,refund.refundId,refund.decisionId,primary.paymentId,50000]);
    assert.equal(reversal.vnd, refund.vnd);
    assert.deepEqual(windowById('M1').rowIds, [primary.id,refund.id]);
    assert.deepEqual(windowById('M2').rowIds, [primary.id,refund.id,reversal.id]);
    assert.deepEqual(reports.authorizedOriginalDayLink, {rowId:refund.id,reversalOutsidePeriod:reversal.id});
    assert.deepEqual(windowById('original-day-at-M2').rowIds, [refund.id]);
    assert.deepEqual(reports.expiredSnapshot, {status:410,code:'REPORT_SNAPSHOT_EXPIRED',nextAction:'REAPPLY'});
    assert.deepEqual(reports.unsupportedDimension, {dimension:'SUBJECT',group:'MONEY',state:'NOT_APPLICABLE'});
    const {initial,draft,beforeApply,afterApply} = reports.applyExample;
    assert.equal(windowById(initial).filter.platform, 'WEB');
    assert.equal(draft.platform, 'APP');
    for (const view of ['screen','details','export']) {
      assert.equal(beforeApply[view], windowById(initial).snapshotId);
      assert.equal(afterApply[view], windowById('opened-on-app').snapshotId);
    }
  });

  test('AC-14: aggregate response and CSV allow only aggregate numbers, safe metadata and no source rows', () => {
    const w = windowById(reports.applied);
    assert.deepEqual(reports.detail, {snapshotId:'M1',rowIds:w.rowIds});
    assert.deepEqual(reports.aggregate, {snapshotId:'M1',totals:w.totals});
    const fields = ['people','paidOrders','primary','excess','gross','refund','reversed','netRefund','net'];
    assert.equal(reports.aggregateCsv, fields.join(',') + '\r\n' + fields.map(k => w.totals[k]).join(',') + '\r\n');
    const {createdAt,readyAt,expiresAt,...metadata} = reports.csvMetadata;
    assert.deepEqual(metadata, {
      snapshotId:'M1',currency:'VND',zone:'Asia/Ho_Chi_Minh',group:'COMMERCE',level:'AGGREGATE',
      scopeVersion:cuts.M1.scopeVersion,definitionVersion:cuts.M1.definitionVersion,filterVersion:cuts.M1.filterVersion,
      watermarks:cuts.M1.watermarks,fromDate:w.filter.from,toDate:w.filter.to,platform:w.filter.platform,rowCount:1,
    });
    assert.ok(Date.parse(createdAt) < Date.parse(readyAt));
    assert.equal(Date.parse(expiresAt) - Date.parse(readyAt), 24 * 60 * 60 * 1000);
    assert.deepEqual(reports.csvLabel, {rowId:'L-1',source:'=Synthetic',cell:"'=Synthetic"});
  });

  test('AC-14: export checks current owner, permissions, scope epoch and ready-file expiry at every gate', () => {
    const {authority,creatorId,scopeVersion,gates} = money.exports;
    assert.deepEqual(gates.map(g => g.id), ['view-only','export-only','aggregate','detail','detail-ok','group-lost','scope-lost','permission-lost','regained','other-owner','before-expiry','at-expiry','after-expiry']);
    for (const g of gates) {
      const a = authority[g.authority];
      const required = ['REPORT.VIEW','REPORT.EXPORT'];
      if (g.level === 'DETAIL') required.push('ORDER.VIEW');
      const allowedScope = a.scopeVersion === scopeVersion && a.groups.includes('COMMERCE');
      let outcome = 'ALLOW';
      if (a.actorId !== creatorId) outcome = 'NOT_FOUND';
      else if (!allowedScope || !required.every(p => a.permissions.includes(p))) outcome = g.gate === 'CREATE' ? 'FORBIDDEN' : 'REVOKED';
      else if (g.gate === 'DOWNLOAD' && g.at >= reports.csvMetadata.expiresAt) outcome = 'EXPIRED';
      assert.equal(g.expected, outcome, g.id);
      if (outcome !== 'ALLOW') assert.deepEqual(g.response, {status:outcome === 'EXPIRED' ? 410 : outcome === 'NOT_FOUND' ? 404 : 403,fileBytes:0}, g.id);
    }
    assert.deepEqual(['group-lost','scope-lost','permission-lost'].map(id => gates.find(g => g.id === id).gate), ['RUN','READY','DOWNLOAD']);
    assert.equal(gates.find(g => g.id === 'at-expiry').at, reports.csvMetadata.expiresAt);
  });
}
