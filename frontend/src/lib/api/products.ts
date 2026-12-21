import { api, unwrap } from "./client";
import type { components, operations } from "./schema";

export type ProductSummary = components["schemas"]["ProductSummary"];
export type ProductSummaryPage = components["schemas"]["ProductSummaryPage"];
export type ProductDetail = components["schemas"]["ProductDetail"];
export type ProductVariant = components["schemas"]["ProductVariant"];
export type ProductImage = components["schemas"]["ProductImage"];
export type ListProductsQuery = NonNullable<operations["listProducts"]["parameters"]["query"]>;

/**
 * 商品列表與搜尋（GET /products）。
 *
 * @example
 * const page = await listProducts({ q: "tee", sort: "price_asc", page: 0, size: 20 });
 * page.content.map((p) => p.name);
 */
export function listProducts(query: ListProductsQuery = {}, client = api): Promise<ProductSummaryPage> {
  return unwrap(client.GET("/products", { params: { query } }));
}

/**
 * 商品詳細頁（GET /products/{slug}）。找不到或沒上架時丟出 code = NOT_FOUND 的 ApiError。
 */
export function getProduct(slug: string, client = api): Promise<ProductDetail> {
  return unwrap(client.GET("/products/{slug}", { params: { path: { slug } } }));
}
