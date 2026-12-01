/**
 * Quy đổi tỷ lệ ra số câu (TSA D-22, D-27), bản TypeScript của `Percentages`. Tính trên số nguyên (tỷ lệ nhân
 * `PERCENT_SCALE`) nên tỷ lệ lẻ một chữ số thập phân không bị sai số dấu phẩy động.
 */

const PERCENT_SCALE = 10_000;
const FULL = 100 * PERCENT_SCALE;

export const scaledPercent = (percent: number): number => Math.round(percent * PERCENT_SCALE);

/** Tổng tỷ lệ, cộng trên số nguyên (33,3 + 33,3 + 33,4 đúng bằng 100). */
export function percentSum(percents: readonly number[]): number {
  return percents.reduce((total, percent) => total + scaledPercent(percent), 0) / PERCENT_SCALE;
}

/** Phần dư lớn nhất; hòa thì mục đứng trước. Đích là tổng lý thuyết làm tròn, nên tổng khác 100 % không được bù cho đủ. */
export function apportion(percents: readonly number[], total: number): number[] {
  const shares = percents.map((percent) => scaledPercent(percent) * total);
  const counts = shares.map((share) => Math.floor(share / FULL));
  const target = Math.floor((2 * shares.reduce((sum, share) => sum + share, 0) + FULL) / (2 * FULL));
  const missing = Math.max(0, target - counts.reduce((sum, count) => sum + count, 0));
  const ranked = shares.map((share, index) => ({ index, rest: share % FULL })).sort((a, b) => b.rest - a.rest || a.index - b.index);
  for (const { index } of ranked.slice(0, missing)) counts[index]! += 1;
  return counts;
}

/** Số câu của một mục "ít nhất": làm tròn lên. */
export function ceilPercent(percent: number, total: number): number {
  return Math.ceil((scaledPercent(percent) * total) / FULL);
}

export interface PercentShare {
  percent: number;
  atLeast: boolean;
}

/** Danh sách trộn: mục "đúng" chia cùng một mục tự do ẩn đứng cuối, mục "ít nhất" làm tròn lên. `null`: mục "đúng" quá 100 %. */
export function mixedCounts(shares: readonly PercentShare[], total: number): number[] | null {
  const exact = shares.filter((share) => !share.atLeast).map((share) => share.percent);
  const free = (FULL - exact.reduce((sum, percent) => sum + scaledPercent(percent), 0)) / PERCENT_SCALE;
  if (free < 0) return null;
  const counts = apportion([...exact, free], total);
  let next = 0;
  return shares.map((share) => (share.atLeast ? ceilPercent(share.percent, total) : counts[next++]!));
}
