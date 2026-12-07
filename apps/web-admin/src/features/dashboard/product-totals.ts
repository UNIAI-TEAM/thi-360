import type { ReceiptDay } from "./report";

type Product = { id: string; name: string; type: string; orders: number; amount: number; latestDay: string };

/** Receipt reports contain both periods. Rank the current period and compute AOV across every paid order. */
export function summarizeProducts(rows: readonly ReceiptDay[], first: string, end: string) {
  const byProduct = new Map<string, Product>();
  let total = 0, orders = 0;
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
    orders += row.orders;
  }
  const products = [...byProduct.values()].sort((a, b) => b.amount - a.amount || a.name.localeCompare(b.name, "vi") || a.id.localeCompare(b.id));
  return { products: products.slice(0, 5), total, orders, average: orders ? Math.round(total / orders) : null };
}
