// Perf test data (B1.1). Run: docker exec -i audit-mongo mongosh --quiet auditdb < backend/perf/seed-catalogs.js
// Clones the "ridge-outdoor" demo store into perf-100, perf-5k and perf-50k and inflates their catalogue with
// copies of its products (new slug and SKU, a spread of prices, categories, 20 % on sale, a few variants).
// Direct Mongo insert on purpose: 50,000 rows through the import endpoint would take hours and measure the importer.
const src = db.stores.findOne({ slug: "ridge-outdoor" });
const srcId = src._id.toString();
const cats = db.categories.find({ storeId: srcId }).toArray();
const prods = db.products.find({ storeId: srcId }).toArray();
const design = db.store_designs.find({ storeId: srcId }).toArray();
const members = db.store_members.find({ storeId: srcId }).toArray();

function clone(slug, name, total) {
  if (db.stores.findOne({ slug })) { print(slug + " exists, skipped"); return; }
  const id = new ObjectId();
  const s = Object.assign({}, src, { _id: id, slug, domainKey: slug + ".perf.test" });
  s.identity = Object.assign({}, src.identity, { name });
  s.domain = Object.assign({}, src.domain, { name: slug + ".perf.test" });
  db.stores.insertOne(s);
  design.forEach(d => db.store_designs.insertOne(Object.assign({}, d, { _id: new ObjectId(), storeId: id.toString() })));
  members.forEach(m => db.store_members.insertOne(Object.assign({}, m, { _id: new ObjectId(), storeId: id.toString() })));
  const catIds = [];
  const newCats = cats.map(c => { const nid = new ObjectId(); catIds.push(nid.toString()); return Object.assign({}, c, { _id: nid, storeId: id.toString() }); });
  db.categories.insertMany(newCats);
  let batch = [];
  for (let i = 0; i < total; i++) {
    const p = prods[i % prods.length];
    const price = Math.round((5 + ((i * 37) % 400) + (i % 100) / 100) * 100) / 100;
    const onSale = i % 5 === 0;
    const doc = Object.assign({}, p, {
      _id: new ObjectId(), storeId: id.toString(),
      title: p.title + (i >= prods.length ? " #" + i : ""),
      slug: p.slug.replace(/-\d+$/, "") + "-" + (i + 1),
      sku: "P-" + String(i + 1).padStart(6, "0"),
      categoryId: catIds[i % catIds.length],
      price: NumberDecimal(String(price)),
      compareAtPrice: onSale ? NumberDecimal(String(Math.round(price * 1.25 * 100) / 100)) : null,
      stock: 5 + (i % 200), status: "active",
    });
    batch.push(doc);
    if (batch.length === 1000) { db.products.insertMany(batch); batch = []; }
  }
  if (batch.length) db.products.insertMany(batch);
  print(slug + " -> " + id + " with " + total + " products");
}
clone("perf-100", "Perf Store 100", 100);
clone("perf-5k", "Perf Store 5k", 5000);
clone("perf-50k", "Perf Store 50k", 50000);
