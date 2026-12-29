# parquet-plugin: Parquet steps for PDI, powered by DuckDB

Two Pentaho Data Integration steps that read and write Apache Parquet through an embedded
[DuckDB](https://duckdb.org) engine:

| Step | Category | Replaces |
|---|---|---|
| **DuckDB Parquet Input** | Input | Parquet Input (big-data-plugin) |
| **DuckDB Parquet Output** | Output | Parquet Output (big-data-plugin) |

The classic Parquet steps in `big-data-plugin` run Parquet-MR through the Hadoop shim layer and a named
cluster. These steps need none of that: the plugin is one step jar plus the DuckDB JDBC driver, and
DuckDB runs inside the PDI JVM. No Hadoop, shim, named cluster or network access is required.

## Install

```bash
mvn package
unzip target/parquet-plugin-*.zip -d <pdi>/data-integration/plugins/
```

Restart Spoon, Pan, Kitchen or Carte. Tested with PDI CE 9.4 (Java 11) and 10.1 (Java 21).

DuckDB ships native libraries for **Linux x64/arm64, Windows x64 and macOS on Apple silicon**.
Intel Macs are not supported by the DuckDB release this plugin uses.

## DuckDB Parquet Input

* **Files, folders or wildcards.** A file, a folder (every `*.parquet` below it, recursively) or a
  local wildcard such as `/data/sales/2026-*.parquet`. Variables are supported.
* **Any PDI VFS location.** `s3://`, `hdfs://`, `pvfs://`, `sftp://` and other non-local locations
  are copied to a private temporary folder through PDI's own VFS (so PDI connections and credentials
  apply) and deleted when the step ends. Folder structure is kept, so Hive partitions still work.
  Wildcards are local only.
* **Get fields** reads the schema without reading data. **Preview** works as in other input steps.
* **Combine files by column name** (default on): files with different columns are aligned by name;
  missing columns are null.
* **Hive partition folders as columns**: `year=2026/month=12/` adds `year` and `month`.
* **Include the source file name**, **row limit**, **DuckDB memory limit**, and
  **do not fail when no files are found**.

Each field names a Parquet column (matched case-insensitively if there is no exact match) and the PDI
type it becomes. Values are read the most direct way: DECIMAL becomes BigNumber exactly,
UTC-adjusted timestamps become exact instants, and conversions that need interpretation (for example
a text column read as a Date) use the field's format mask, as in Text File Input. Nested types (LIST,
STRUCT, MAP) are read as their text form.

| Parquet / DuckDB type | Suggested PDI type |
|---|---|
| BOOLEAN | Boolean |
| TINYINT … BIGINT, HUGEINT, unsigned up to UINTEGER | Integer |
| UBIGINT, UHUGEINT, DECIMAL(p,s) | BigNumber |
| FLOAT, DOUBLE | Number |
| VARCHAR, UUID, TIME, nested types | String |
| DATE | Date |
| TIMESTAMP (any unit), TIMESTAMP WITH TIME ZONE | Timestamp |
| BLOB | Binary |

A Parquet `TIMESTAMP` that is *not* UTC-adjusted is a wall-clock value; it is interpreted in the JVM
time zone, as PDI does for database timestamps.

## DuckDB Parquet Output

* File name with variables, extension, optional date/time stamp or custom format, overwrite,
  create parent folder, add to result.
* **Compression**: SNAPPY (default), ZSTD, GZIP, LZ4_RAW, BROTLI, UNCOMPRESSED. **Rows per row group**.
* **Fields**: leave the table empty to write every incoming field, or choose fields, rename columns
  and set the Parquet type, decimal precision and scale.
* Rows pass through to the next step unchanged.

| PDI type | Default Parquet type |
|---|---|
| String, Internet Address | VARCHAR |
| Integer | BIGINT |
| Number | DOUBLE |
| BigNumber | DECIMAL(length, precision), else DECIMAL(20,10) |
| Boolean | BOOLEAN |
| Date, Timestamp | TIMESTAMP WITH TIME ZONE (UTC-adjusted, microseconds) |
| Binary | BLOB |

Values that do not fit the chosen type (for example 300 in a TINYINT column, or too many digits for a
DECIMAL) stop the step with a message naming the field and value.

**How it writes.** Rows are appended to a DuckDB table and written with one `COPY ... TO ... (FORMAT
PARQUET)` when the input ends. DuckDB keeps the table in memory up to its memory limit and spills the
rest to a temporary folder, so large outputs do not need a large Java heap. The file is written
under a temporary name next to the destination and renamed when complete, so a failed run never leaves
a truncated file. Non-local VFS destinations are written locally first and then copied. With no input
rows, an empty file with the expected columns is written. A step running in several copies writes one
file per copy (`name_<copy>.parquet`).

## Delta Lake and Apache Iceberg (offline)

Parquet Input has a **Table format** setting: `PARQUET` (files, folders, wildcards), `DELTA` (Delta Lake table
folders, latest version) or `ICEBERG` (table folders or `*.metadata.json` files). Several tables are combined by
column name. In the DuckDB SQL step, `delta_scan('…')` and `iceberg_scan('…')` work directly.

They are read with DuckDB's signed `delta`, `iceberg` and `avro` extensions, **bundled in the plugin**
(`duckdb_extensions/`), so no internet access is needed and DuckDB never downloads code at run time. The build
downloads them once from `extensions.duckdb.org` into `.duckdb-extension-cache/`. Iceberg tables without a
`version-hint.text` (written through a catalog) use the highest-numbered metadata file; moved tables work.
Tables must be on local or mounted storage. Reading only; writing Delta/Iceberg is not supported.

All four platforms are bundled by default (about 550 MB unpacked). Build for just your servers to keep the plugin
small, for example `mvn package -Dduckdb.platform.osx_arm64=false -Dduckdb.platform.windows_amd64=false
-Dduckdb.platform.linux_arm64=false` for Linux x64 only, or `-Dduckdb.extensions.skip=true` for none.

`samples/data/lake/` holds a two-version Delta table and an Iceberg table (`generate-lake-tables.py` recreates them).

## DuckDB SQL

A **DuckDB SQL** step (Transform category) runs a SQL query in the same embedded DuckDB engine:

* **Over incoming rows** — they are loaded into a table (named `input` by default, configurable) that the query
  can select from, join, aggregate and window over. Types follow the Parquet Output defaults (decimals stay exact).
* **Over files** — the query can read files directly: `read_parquet('…/**/*.parquet')`, `read_csv_auto('…')`,
  `read_json_auto('…')`, and join them with the incoming rows.
* **As an input step** — with no incoming hop it only runs the query (for example SQL over a data lake folder).
* Output fields come from the query: use **Get fields** (which describes the query without running it) or leave
  the table empty to derive them at run time. Variables in the SQL are replaced when enabled. **Preview** works.
* Incoming rows are held by DuckDB, which spills to a temporary folder beyond the memory limit.

Result types map as for Parquet Input; `sum()`/`count()` over integers (DuckDB `HUGEINT`) become PDI Integers, and a
value beyond the 64-bit range fails with an error rather than being truncated.

### Visual query builder

The DuckDB SQL dialog's **Build query...** button opens a builder for people who don't write SQL: **Sources**
(the incoming stream and Parquet/CSV/JSON/Delta/Iceberg files or folders), **Joins**, **Columns** (aggregates,
calculated expressions, output names; grouping is automatic), **Filters** (AND/OR groups, values typed from the
column) and **Sort and limit**, with the generated SQL shown live. **Test** runs the query on sample rows taken
from the previous steps; **Use SQL** puts it in the editor. The builder's settings are saved with the step, so it
reopens where it was left; SQL edited by hand afterwards is not read back (you are warned before it is replaced).

**User guide, step by step with screenshots: [docs/duckdb-sql.md](docs/duckdb-sql.md).**
`samples/06-revenue-by-country-query-builder.ktr` is the guide's worked example.

## Licensing (pilot, CWDI-140)

Both steps require the **`plugin.duckdb-parquet`** entitlement in this machine's signed PDI activation, checked through
PDI's shared plugin-licensing runtime (`pentaho-kettle:kettle-license`, `LicenseEnforcement.requireEntitlement`):

* **Where it is checked:** at the start of each step run, before DuckDB is opened or any file is read or written.
* **Preview without a license** (CWDI-162/163): a Spoon Preview, or the query builder's Test sampling, of Parquet
  Input or DuckDB SQL runs capped at 100 rows and logs why; Parquet Output refuses (it writes files). Real runs
  (Spoon Run, Pan, Kitchen, Carte, the server) are never capped: they run in full with the license or not at all.
* **Free design time** (CWDI-158/161): opening, editing and saving transformations, **Get fields** (schemas only),
  and the query builder with **Read columns** and its **Test** (at most 20 rows) need no license, also on PDI CE.
* **Denied** (no license, core-only, a different plugin's grant, an expired or not-yet-active grant): the step fails
  its initialization, the transformation fails (Pan exits non-zero) and nothing is read or written. The message names
  the step, the entitlement and the runtime's reason.
* **A PDI without the licensing runtime** (for example stock PDI CE) is refused with an "upgrade PDI" message;
  the plugin never runs unlicensed.
* Nothing is cached: every run re-checks, so expiry and newly imported activations take effect on the next run.

The runtime is a `provided` dependency and is not bundled. During the pilot it is the build of pentaho-kettle PR #153
vendored in `vendor/m2`; replace it with the approved released version before shipping.
`pilot/license-e2e/run-matrix.sh` re-runs the end-to-end allow/deny matrix with test activations.

## Metadata injection

Both steps support metadata injection for every setting and for the files and fields tables.

## Samples

`samples/data/` holds a small retail data set (generated by `samples/data/generate-sample-data.sql`, deterministic):
30,000 order lines for Oct–Dec 2026 in Hive-style partitions (`orders/year=2026/month=10/…`), 500 customers and 60
products. About 1% of the order lines carry realistic defects (missing customer, zero or negative quantity, missing
price, unknown product) for the data-quality sample. Every transformation writes to `samples/output/`.

| Transformation | Use case | Steps used with Parquet Input |
|---|---|---|
| `01-monthly-revenue-report.ktr` | Finance/BI extract: net revenue per month, country and customer segment as CSV | Filter rows, Stream lookup, Calculator, Sort rows, Group by, Text file output |
| `02-curate-orders-for-analytics.ktr` | Raw to curated data lake layer: enrich orders and write a typed Parquet table | Stream lookup (×2), Value mapper, Calculator, Get system info, Select values, **Parquet Output** |
| `04-customer-rfm-segmentation.ktr` | Marketing: score every customer on recency, frequency and monetary value and assign a segment | **DuckDB SQL** over incoming customers joined to order files, with NTILE window functions |
| `06-revenue-by-country-query-builder.ktr` | Revenue by country and segment with SQL generated by the visual query builder | **DuckDB SQL** (built visually): stream joined to Parquet files, filters, group by, calculated column |
| `05-top-products-per-country.ktr` | Merchandising: top 3 products by revenue per country | **DuckDB SQL** as an input step over three Parquet files, with ROW_NUMBER() |
| `03-order-data-quality-gate.ktr` | Validate an incoming feed: valid rows to Parquet, rejects to CSV with reason and source file | Stream lookup, JavaScript, Filter rows, Select values, **Parquet Output**, Text file output, Sort rows, Group by, Write to log |

```bash
./pan.sh -file=<repo>/samples/01-monthly-revenue-report.ktr
```

The outputs were checked against the same logic in SQL: report totals, curated values and timestamps, and the
valid/rejected split all match exactly; samples 04 and 05 match the same SQL run directly in DuckDB. `write-sample.ktr` and `read-sample.ktr` are minimal smoke tests (100,000
generated rows written and read back; set the `LIMIT` parameter to sample).

## Known limitations

* Input from remote VFS locations is copied to local temporary storage before reading.
* The output step writes one file per step copy; it does not split output into several files by
  size or partition.
* Input files are configured on the step; reading file names from a previous step is not supported yet.

## Build

```bash
mvn package     # runs the tests and builds target/parquet-plugin-<version>.zip
```

Kettle is a `provided` dependency (compiled against 10.2; the step API used is the same in 9.4–11.x).

## Plugin package (.hpk)

CI also builds `parquet-plugin-<version>.hpk`, the package the Helix Plugin Manager installs (`pdi-plugins install`, Tray,
the Helix server). Its manifest is [helix-plugin.json](helix-plugin.json); the build writes the version into it. The
`kettle-lines` job checks that the plugin compiles to the same classes against every Kettle line the manifest names
(9.4, 10.1, 11.1), so one package serves them all. The package is kept with the build artifacts only; it is not
published or signed yet.
