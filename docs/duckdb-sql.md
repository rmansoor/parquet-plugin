# DuckDB SQL step and query builder: user guide

The **DuckDB SQL** step answers questions like "revenue by country and customer segment" in one step. It joins,
filters, groups and sorts the rows coming into the step together with Parquet, CSV, JSON, Delta Lake or Iceberg
files, with no database server. You don't have to write SQL: the **query builder** lets you pick sources, columns
and filters from lists and writes the SQL for you.

* [Try it in 5 minutes](#try-it-in-5-minutes)
* [The DuckDB SQL step](#the-duckdb-sql-step)
* [The query builder, step by step](#the-query-builder-step-by-step) (worked example: revenue by country)
* [Reopening the builder and hand-edited SQL](#reopening-the-builder-and-hand-edited-sql)
* [Reference: types, operators and aggregates](#reference)
* [Troubleshooting](#troubleshooting)

The screenshots were taken from the dialogs in PDI CE 10.1 on macOS, using the sample data in `samples/data`.

---

## Try it in 5 minutes

1. **Use a test copy of PDI.** The user's test copy is `~/Downloads/pdi-ce-10.1-S/data-integration`. Close Spoon
   before you install: replacing a plugin while Spoon runs can crash it.
2. **Install the latest build** (built from `main`, which needs no license). Either copy the plugin jar over the
   installed one:

   ```bash
   cp ~/Developer/parquet-plugin/target/parquet-plugin-1.0.0-SNAPSHOT.jar \
      ~/Downloads/pdi-ce-10.1-S/data-integration/plugins/parquet-plugin/
   ```

   or install every Crosswalk plugin from its last build and check them all (a few minutes):

   ```bash
   ~/Developer/crosswalk-pdi-showcase/single-node.sh --skip-build
   ```

   To build from source first, run `mvn package` in `~/Developer/parquet-plugin` (or `single-node.sh` without
   `--skip-build`).
3. **Start Spoon** (`./spoon.sh`) and open `~/Developer/parquet-plugin/samples/06-revenue-by-country-query-builder.ktr`.
4. Double-click **Revenue by country and segment (built SQL)** and choose **Build query...**. The builder opens
   with the whole query filled in, tab by tab, exactly as the [worked example](#the-query-builder-step-by-step)
   builds it. (The sample names its incoming table `customers`; a new step uses `input`.)
5. Choose **Test**, accept 1000 sample rows, and you see revenue by country and segment.
6. To practise, add a new **DuckDB SQL** step after **Read customers** and build the same query from scratch with
   the worked example.

---

## The DuckDB SQL step

**Where:** Design tab → **Transform** → **DuckDB SQL**.

![The DuckDB SQL step dialog for a new step](images/duckdb-sql-step-dialog-new.png)

| Setting | What it does |
|---|---|
| **Table name for incoming rows** | The rows arriving on the step's hop are loaded into a table with this name (default `input`). Your query reads them with `FROM input`. |
| **DuckDB memory limit** | For example `4GB`. Beyond it DuckDB spills to a temporary folder instead of failing. Empty: 80% of memory. |
| **Replace variables in the SQL** | Replaces `${VARIABLE}` in the SQL before it runs (on by default). |
| **SQL query** | The query. Type it, or choose **Build query...** to build it visually. |
| **Output fields** | The columns the step sends on. **Get Fields** reads them from the query without running it; leave the table empty to take them from the query at run time. |
| **Preview** | Runs the transformation up to this step and shows its rows. |

### What it can read

| Source | In the SQL | In the builder |
|---|---|---|
| The incoming rows | `FROM input` (the table name above) | Type **STREAM** |
| Parquet file or folder (with sub-folders, such as `year=2026/month=10`) | `read_parquet('/data/orders/**/*.parquet')` | Type **PARQUET**, a file or folder |
| CSV / JSON files | `read_csv_auto('/data/x.csv')`, `read_json_auto('/data/x.json')` | Type **CSV** / **JSON** |
| Delta Lake table (latest version) | `delta_scan('/lake/products_delta')` | Type **DELTA**, the table folder |
| Apache Iceberg table | `iceberg_scan('/lake/warehouse/customers')` | Type **ICEBERG**, the table folder or a `metadata.json` |

Delta and Iceberg work offline: the DuckDB extensions they need are bundled with the plugin.

With **no** incoming hop, the step is an input step: it just runs the query (for example over a folder of Parquet
files).

### Variables and portable paths

Write file locations with variables so the transformation works on any machine:

* `${Internal.Entry.Current.Directory}` is the folder the `.ktr` file is in. `${Internal.Entry.Current.Directory}/data/orders`
  means "the `data/orders` folder next to this transformation".
* Your own variables (`${DATA_DIR}`) and parameters work too.

The builder keeps variables in the SQL it writes and only resolves them to read columns and to test.

### When to use it instead of standard steps

| Use DuckDB SQL when… | Use standard PDI steps when… |
|---|---|
| You join, group and sort large data in one go (Group By and Merge Join need sorted input; this step doesn't). | The logic is row by row: calculations, lookups, routing, cleansing. |
| The data is in Parquet/Delta/Iceberg/CSV files and you want only part of it. | The data is in a database: query it there with Table Input. |
| You need window functions (rank, running totals, previous period) or pivots. | Each step's logic should be visible on the canvas for others. |
| The question is easier to describe as "these columns, from these sources, where…, per…" | You need to stream rows without holding them (this step holds its input until it has all of it). |

---

## The query builder, step by step

**Goal (sample 06):** net revenue, units and order lines **per country and customer segment**, for completed
orders only, highest revenue first. The customers come into the step from the **Read customers** step before it;
the orders are a folder of Parquet files.

Open the DuckDB SQL step and choose **Build query...**. The builder has five tabs. Under them, **Generated SQL**
shows the SQL as you go, or what is still missing (for example `-- Source 'o' is not joined; add a join or remove
it`). The buttons are **Use SQL**, **Test** and **Cancel**.

### 1. Sources: where the data comes from

When the step has an incoming hop, the builder starts with one source: the incoming rows, type **STREAM**, alias
`i`.

![The Sources tab when the builder opens](images/duckdb-sql-builder-sources-start.png)

1. **Rename the alias** to something short that you will recognise: click the **Alias** cell and type `c` (for
   customers). An alias is how the other tabs name this source: `c.country_code` is "the `country_code` column of
   the customers".
2. **Add the orders folder:** choose **Add folder...**, pick `samples/data/orders`. The builder adds a row with a
   suggested alias and guesses the type (**PARQUET**). Use **Add file...** for a single file. Set the alias to
   `o`.
3. **Make the path portable:** replace the start of the location with the variable, so it reads
   `${Internal.Entry.Current.Directory}/data/orders`.
4. Choose **Read columns**. The list on the right shows every column of every source and its type.

![Sources: the incoming customers (c) and the orders folder (o), with their columns](images/duckdb-sql-builder-1-sources.png)

The first source is the main one. Every other source must be joined to it on the next tab; until then the SQL
area says so.

> **Type** can be changed from the list: STREAM, PARQUET, CSV, JSON, DELTA, ICEBERG. A folder of Parquet files
> includes its sub-folders; a CSV or JSON folder reads every `.csv` or `.json` file in it.

### 2. Joins: how the sources fit together

One row per pair of matching columns.

| Column | Choose | Means |
|---|---|---|
| **Join type** | `INNER` | Keep only customers that have orders (and orders that have a customer). |
| **Source to join** | `o` | The source you are adding. |
| **Column** | `c.customer_id` | A column of a source already in the query… |
| **equals column** | `o.customer_id` | …equal to this column of the new source. |

![Joins: orders joined to customers on customer_id](images/duckdb-sql-builder-2-joins.png)

Join types: **INNER** (only matches), **LEFT** (every row of the earlier sources, with empty values where the new
source has no match), **RIGHT** (every row of the new source), **FULL** (every row of both). For a key made of two
columns (say `country` and `year`), add two rows with the same source to join.

### 3. Columns: what comes out (and grouping)

Each row is one output column. Leave the table empty to output every column.

| # | Column | Aggregate | Expression (optional) | Output name |
|---|---|---|---|---|
| 1 | `c.country_code` | | | `country` |
| 2 | `c.segment` | | | `segment` |
| 3 | `o.order_id` | `COUNT` | | `order_lines` |
| 4 | `o.quantity` | `SUM` | | `units` |
| 5 | | | `sum(o.quantity * o.unit_price * (1 - o.discount_pct))` | `net_revenue` |

![Columns: two group columns, two aggregates and a calculated column](images/duckdb-sql-builder-3-columns.png)

* **Rename** a column with **Output name**. Empty keeps the column name (or `sum_quantity` and so on for
  aggregates).
* **Group and aggregate:** there is no separate grouping tab. As soon as **any** column has an aggregate (SUM,
  AVG, MIN, MAX, COUNT, COUNT_DISTINCT), every column **without** one becomes a "per" column. Here: totals **per
  country and segment**. The SQL shows the matching `GROUP BY`.
* **Calculated columns:** type a formula in **Expression** instead of picking a column. Refer to columns as
  `alias.column`. The formula above multiplies quantity by price and the discount factor, then sums it. A formula
  that contains a sum, count, avg, min or max is treated as an aggregate, so it isn't grouped by. Useful
  formulas: `round(x, 2)`, `upper(c.country_code)`, `year(o.order_ts)`, `coalesce(o.discount_pct, 0)`,
  `CASE WHEN o.quantity > 3 THEN 'bulk' ELSE 'single' END`.
* **Distinct rows only** removes duplicate rows from the result.

### 4. Filters: which rows count

Each filter is a column, an operator and a value. The **And/Or** column says how a filter joins the one above it.

For sample 06, keep completed orders with a positive quantity and a known price:

| And/Or | Column | Operator | Value |
|---|---|---|---|
| | `o.status` | `=` | `COMPLETED` |
| AND | `o.quantity` | `>` | `0` |
| AND | `o.unit_price` | `IS NOT NULL` | |

![Filters for sample 06](images/duckdb-sql-builder-4-filters.png)

**AND and OR.** AND binds tighter than OR, like "and" in a sentence: rows above an OR form one group, rows below
it another, and a row only has to match **one** group. The builder writes the brackets so the SQL reads the same
way. This example (not part of sample 06) means *(completed orders with quantity above 0) **or** (web or mobile
orders since 1 November whose SKU starts with `SKU-00`)*:

![Filters with an OR group, IN, a date and LIKE](images/duckdb-sql-builder-4-filters-or-example.png)

**Values are typed from the column**, so you type them plainly, without quotes:

| Column type | Type the value as | Example | Becomes |
|---|---|---|---|
| Number | digits, `.` for decimals | `100.50` | `100.50` (a wrong value like `ten` is refused) |
| Date | `yyyy-MM-dd` | `2026-11-01` | `DATE '2026-11-01'` |
| Timestamp | `yyyy-MM-dd` or `yyyy-MM-dd HH:mm:ss` | `2026-11-01` | `TIMESTAMP… '2026-11-01 00:00:00'` |
| True/false | `true`/`false` (or `Y`/`N`, `1`/`0`) | `Y` | `true` |
| Text | as is; quotes are handled for you | `O'Brien` | `'O''Brien'` |

Operators: `=`, `<>` (not equal), `<`, `<=`, `>`, `>=`; **IN** / **NOT IN** take a comma-separated list
(`WEB, MOBILE`); **LIKE** / **NOT LIKE** match a pattern, `%` for any text and `_` for one character (`SKU-00%`);
**IS NULL** / **IS NOT NULL** take no value.

### 5. Sort and limit

**Column or output name:** sort by an output name from the Columns tab (here `net_revenue`) or by any
`alias.column`. **Direction:** `ASC` (smallest first) or `DESC` (largest first). **Maximum rows** keeps only the
first rows after sorting (for a "top 10"); 0 or empty keeps all.

![Sort by net revenue, largest first; the finished SQL](images/duckdb-sql-builder-5-sort.png)

The finished query, as generated:

```sql
SELECT "c"."country_code" AS "country",
       "c"."segment" AS "segment",
       count("o"."order_id") AS "order_lines",
       sum("o"."quantity") AS "units",
       sum(o.quantity * o.unit_price * (1 - o.discount_pct)) AS "net_revenue"
FROM "input" "c"
JOIN read_parquet('${Internal.Entry.Current.Directory}/data/orders/**/*.parquet', union_by_name = true) "o" ON "c"."customer_id" = "o"."customer_id"
WHERE "o"."status" = 'COMPLETED'
  AND "o"."quantity" > 0
  AND "o"."unit_price" IS NOT NULL
GROUP BY "c"."country_code", "c"."segment"
ORDER BY "net_revenue" DESC
```

### Test

**Test** runs the query and shows its first 20 rows.

When the query reads the incoming rows (a STREAM source), the builder first asks how many rows to take from the
steps before this one:

![Test asks how many sample rows to take from the previous steps](images/duckdb-sql-test-sample-prompt.png)

Choose **OK** and the transformation runs in preview mode, like Spoon's Preview, until that many rows reach this
step; those rows fill the stream for the test. The answer is kept until you close the builder, so later tests are
quick. **Cancel** tests with an empty stream (useful to check columns and syntax only). Steps before this one that
write output may write while sampling, as with Preview.

![The test result: revenue per country and segment](images/duckdb-sql-test-result.png)

### Use SQL

**Use SQL** puts the SQL in the step's editor and fills **Output fields** from it. Choose **OK** to keep it.

![The step after Use SQL](images/duckdb-sql-step-dialog-built.png)

---

## Reopening the builder and hand-edited SQL

The step saves what you built along with the transformation. **Build query...** reopens every tab as you left
it, with the columns read again:

![The builder reopened with the saved filters](images/duckdb-sql-builder-reopened.png)

The builder can't read SQL written or changed by hand. So:

* **You changed the builder's SQL in the editor**, then choose **Build query...**: a warning says the SQL was
  changed by hand and that the builder opens with what it built last. **OK** continues; choosing **Use SQL** there
  replaces your hand-edits. **Cancel** keeps your SQL and closes the warning.
* **The SQL was written by hand** (never built): the warning says the builder starts empty, and **Use SQL**
  replaces the current SQL.

Tip: build as much as you can in the builder, then make small hand-edits last, and keep a copy before you rebuild.

---

## Reference

| Builder | Options |
|---|---|
| Source types | STREAM, PARQUET, CSV, JSON, DELTA, ICEBERG |
| Join types | INNER, LEFT, RIGHT, FULL |
| Aggregates | SUM, AVG, MIN, MAX, COUNT, COUNT_DISTINCT (COUNT with an empty column counts rows) |
| Operators | `=` `<>` `<` `<=` `>` `>=` LIKE, NOT LIKE, IN, NOT IN, IS NULL, IS NOT NULL |
| Test | first 20 rows; stream sample 1000 rows by default |

Result types become PDI types as in DuckDB Parquet Input: integers → Integer, decimals → BigNumber (exact),
doubles → Number, text → String, dates → Date, timestamps → Timestamp, true/false → Boolean. A count or sum of
integers that would exceed the 64-bit range fails with an error rather than being cut off.

---

## Troubleshooting

| You see | Why, and what to do |
|---|---|
| **Test shows no rows** from the incoming stream | You chose Cancel at the sample prompt, or the step has no incoming hop, or the steps before returned no rows. Reopen the builder and choose Test again; check the steps before with Preview. |
| **Test shows no rows** from files | The filters exclude everything (try removing them one at a time), or the join found no matching keys (try a LEFT join to see unmatched rows). |
| `-- Source 'o' is not joined; add a join or remove it` | Every source after the first needs a row on the Joins tab. |
| `-- … has no column '…'` / `Unknown source '…'` | A column refers to a source alias or column that doesn't exist: pick it from the list rather than typing, and choose **Read columns** after changing a source. |
| `… is numeric; 'ten' is not a number` | Number columns need number values (`.` as decimal point, no thousands separator). |
| `… is a date; write '…' as yyyy-MM-dd[ HH:mm:ss]` | Dates are written `2026-11-01`, not `11/01/2026`. |
| `The columns of a source could not be read` | The path is wrong, or a variable has no value here: check the path, and that `${Internal.Entry.Current.Directory}` is only used in a saved transformation (save it first). |
| No such file at run time but Test worked | The transformation runs from another folder or machine: use `${Internal.Entry.Current.Directory}` or a variable, not an absolute path. |
| `The step has no incoming fields; remove the stream source or connect a hop` | The STREAM source needs a hop into the step. |
| Step fails: `… cannot run: this PDI build does not include plugin licensing, which the DuckDB Parquet plugin (plugin.duckdb-parquet) requires` | You installed the **licensed** build (`feat/license-entitlement`) on a PDI without the licensing runtime. Install the `main` build, or a PDI with plugin licensing and an activation that includes `plugin.duckdb-parquet`. |
| Step fails: `… this machine's PDI license does not allow the DuckDB Parquet plugin` | Licensed build: the activation doesn't include the plugin, or it expired. Import the refreshed activation from the license portal. |
| Out of memory on large data | Set **DuckDB memory limit** (for example `4GB`); DuckDB then spills to disk. |
