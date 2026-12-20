import { sleep } from "k6";
import { PUB, get, json, shape, thresholds } from "./common.js";
export const options = { ...shape(), thresholds };

export default function () {
  get(`${PUB}/config`, "config");
  const cats = json(get(`${PUB}/categories`, "categories")) || [];
  get(`${PUB}/home`, "home");
  const slug = cats.length ? cats[__ITER % cats.length].slug : "";
  const list = json(get(`${PUB}/products?category=${slug}&page=1&pageSize=24&sort=featured`, "collection"));
  const items = (list && list.items) || [];
  if (items.length) get(`${PUB}/products/${items[__ITER % items.length].slug}`, "product");
  get(`${PUB}/search?q=ball`, "search");
  sleep(1);
}
