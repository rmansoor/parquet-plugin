# Parquet steps for PDI, powered by DuckDB

Two Pentaho Data Integration steps that read and write Apache Parquet through an embedded
[DuckDB](https://duckdb.org) engine:

| Step | Category | Replaces |
|---|---|---|
| **Parquet Input (DuckDB)** | Input | Parquet Input (big-data-plugin) |
| **Parquet Output (DuckDB)** | Output | Parquet Output (big-data-plugin) |

The classic Parquet steps in `big-data-plugin` run Parquet-MR through the Hadoop shim layer and a named
cluster. These steps need none of that: the plugin is one step jar plus the DuckDB JDBC driver, and
DuckDB runs inside the PDI JVM. No Hadoop, shim, named cluster or network access is required.

## Install

```bash
mvn package
unzip target/pdi-duckdb-parquet-plugin-*.zip -d <pdi>/data-integration/plugins/
```

Restart Spoon, Pan, Kitchen or Carte. Tested with PDI CE 9.4 (Java 11) and 10.1 (Java 21).

DuckDB ships native libraries for **Linux x64/arm64, Windows x64 and macOS on Apple silicon**.
Intel Macs are not supported by the DuckDB release this plugin uses.

## Parquet Input (DuckDB)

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
| TINYINT … BIGINT, unsigned up to UINTEGER | Integer |
| UBIGINT, HUGEINT, DECIMAL(p,s) | BigNumber |
| FLOAT, DOUBLE | Number |
| VARCHAR, UUID, TIME, nested types | String |
| DATE | Date |
| TIMESTAMP (any unit), TIMESTAMP WITH TIME ZONE | Timestamp |
| BLOB | Binary |

A Parquet `TIMESTAMP` that is *not* UTC-adjusted is a wall-clock value; it is interpreted in the JVM
time zone, as PDI does for database timestamps.

## Parquet Output (DuckDB)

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

## Metadata injection

Both steps support metadata injection for every setting and for the files and fields tables.

## Samples

`samples/write-sample.ktr` writes 100,000 rows to `samples/out/sales.parquet`;
`samples/read-sample.ktr` reads them back (set the `LIMIT` parameter to sample).

```bash
./pan.sh -file=<repo>/samples/write-sample.ktr
./pan.sh -file=<repo>/samples/read-sample.ktr -param:LIMIT=3
```

## Known limitations

* Input from remote VFS locations is copied to local temporary storage before reading.
* The output step writes one file per step copy; it does not split output into several files by
  size or partition.
* Input files are configured on the step; reading file names from a previous step is not supported yet.

## Build

```bash
mvn package     # runs the tests and builds target/pdi-duckdb-parquet-plugin-<version>.zip
```

Kettle is a `provided` dependency (compiled against 10.2; the step API used is the same in 9.4–11.x).
