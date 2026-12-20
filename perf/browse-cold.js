// Worst case for the cache: every request is a listing nobody asked for before (random page, sort, price window).
import { sleep } from "k6";
import { PUB, get, shape, thresholds } from "./common.js";
export const options = { ...shape(), thresholds };
const sorts = ["featured", "low", "high", "new", "rated"];
export default function () {
  const page = 1 + Math.floor(Math.random() * 40);
  const sort = sorts[Math.floor(Math.random() * sorts.length)];
  const min = Math.floor(Math.random() * 200);
  get(`${PUB}/products?page=${page}&pageSize=24&sort=${sort}&minPrice=${min}&maxPrice=${min + 150}`, "collection-cold");
  sleep(1);
}
