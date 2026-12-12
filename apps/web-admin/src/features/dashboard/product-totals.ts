import type { ReceiptDay } from "./report";

type Product = { id: string; name: string; type: string; orders: number; amount: number; latestDay: string };

/** Receipt reports contain both periods. Rank the current period and compute AOV across every paid order. */
export function summarizeProducts(rows: readonly ReceiptDay[], first: string, end: string) {
  const byProduct = new Map<string, Product>();
  const dayExactOrders = new Map<string, number>();
  const dayFallbackOrders = new Map<string, number>();
  let total = 0;
  for (const row of rows) {
    if (row.day < first || row.day > end || row.orders <= 0 || row.amountVnd <= 0) continue;
    const key = row.productType + ":" + row.productId;
    const product = byProduct.get(key) ?? { id: row.productId, name: row.productName,
      type: row.productType, orders: 0, amount: 0, latestDay: row.day };
    if (row.day >= product.latestDay) { product.name = row.productName; product.latestDay = row.day; }
    product.orders += row.orders;
    product.amount += row.amountVnd;
    byProduct.set(key, product);
    total += row.amountVnd;
    if (row.dayOrders != null) {
      dayExactOrders.set(row.day, row.dayOrders);
    } else {
      dayFallbackOrders.set(row.day, (dayFallbackOrders.get(row.day) ?? 0) + row.orders);
    }
  }
  const activeDays = new Set([...dayExactOrders.keys(), ...dayFallbackOrders.keys()]);
  let orders = 0;
  for (const day of activeDays) {
    orders += dayExactOrders.get(day) ?? dayFallbackOrders.get(day) ?? 0;
  }
  const products = [...byProduct.values()].sort((a, b) => b.amount - a.amount || a.name.localeCompare(b.name, "vi") || a.id.localeCompare(b.id));
  return { products: products.slice(0, 5), total, orders, average: orders ? Math.round(total / orders) : null };
}
