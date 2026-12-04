-- Generates the sample retail data set used by the sample transformations.
-- Deterministic (no random()), so regenerating produces identical data.
-- Run from this folder:  duckdb < generate-sample-data.sql
--   (or with any DuckDB client; the files are written relative to the working directory)

-- pick(n, seed): a deterministic integer in [0, n)
CREATE OR REPLACE MACRO pick(n, seed) AS CAST(hash(seed) % n AS INTEGER);

-- 500 customers in 8 countries and 3 segments
COPY (
  SELECT
    i AS customer_id,
    ['Ava','Liam','Mia','Noah','Zoë','Hiro','Lucas','Emma','Mateo','Sofia','Yuki','Oliver'][1 + pick(12, i)]
      || ' ' ||
    ['Smith','García','Müller','Tanaka','Martin','Silva','Brown','Rossi','Dubois','Kim'][1 + pick(10, i * 31)]
      AS customer_name,
    'customer' || i || '@example.com' AS email,
    ['US','US','US','CA','GB','DE','FR','AU','JP','BR'][1 + pick(10, i * 7)] AS country_code,
    ['Consumer','Consumer','Small Business','Enterprise'][1 + pick(4, i * 13)] AS segment,
    DATE '2023-01-01' + pick(1300, i * 17) AS signup_date
  FROM range(1, 501) t(i)
) TO 'customers.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);

-- 60 products in 5 categories
COPY (
  SELECT
    'SKU-' || lpad(CAST(i AS VARCHAR), 4, '0') AS sku,
    ['Electronics','Home','Outdoor','Office','Apparel'][1 + i % 5] || ' item ' || i AS product_name,
    ['Electronics','Home','Outdoor','Office','Apparel'][1 + i % 5] AS category,
    CAST(5 + pick(49500, i * 3) / 100.0 AS DECIMAL(10, 2)) AS list_price
  FROM range(1, 61) t(i)
) TO 'products.parquet' (FORMAT PARQUET, COMPRESSION ZSTD);

-- ~30,000 order lines over Oct-Dec 2026, partitioned by year and month (Hive style).
-- About 1% of the rows carry the kind of defects a real feed has, for the data-quality sample:
-- a missing customer, a zero/negative quantity, a missing price or an unknown product.
COPY (
  WITH o AS (
    SELECT
      i AS order_id,
      TIMESTAMPTZ '2026-10-01 00:00:00+00' + to_seconds(CAST(pick(92 * 86400, i * 11) AS BIGINT)) AS order_ts,
      1 + pick(500, i * 5) AS customer_id,
      'SKU-' || lpad(CAST(1 + pick(60, i * 19) AS VARCHAR), 4, '0') AS sku,
      CAST(1 + pick(5, i * 23) AS INTEGER) AS quantity,
      ['WEB','WEB','STORE','MOBILE'][1 + pick(4, i * 29)] AS channel,
      ['COMPLETED','COMPLETED','COMPLETED','COMPLETED','COMPLETED','COMPLETED','COMPLETED','COMPLETED',
       'CANCELLED','RETURNED'][1 + pick(10, i * 37)] AS status,
      [0.0, 0.0, 0.0, 0.05, 0.10, 0.15][1 + pick(6, i * 41)] AS discount_pct,
      pick(400, i * 43) AS defect
    FROM range(1, 30001) t(i)
  )
  SELECT
    o.order_id,
    o.order_ts,
    CASE WHEN o.defect = 0 THEN NULL ELSE o.customer_id END AS customer_id,
    CASE WHEN o.defect = 1 THEN 'SKU-9999' ELSE o.sku END AS sku,
    CASE WHEN o.defect = 2 THEN 0 WHEN o.defect = 3 THEN -1 ELSE o.quantity END AS quantity,
    CASE WHEN o.defect = 4 THEN NULL ELSE p.list_price END AS unit_price,
    o.discount_pct,
    o.channel,
    o.status,
    year(o.order_ts AT TIME ZONE 'UTC') AS year,
    month(o.order_ts AT TIME ZONE 'UTC') AS month
  FROM o LEFT JOIN read_parquet('products.parquet') p ON p.sku = o.sku
  ORDER BY o.order_id
) TO 'orders' (FORMAT PARQUET, COMPRESSION ZSTD, PARTITION_BY (year, month), OVERWRITE_OR_IGNORE);
