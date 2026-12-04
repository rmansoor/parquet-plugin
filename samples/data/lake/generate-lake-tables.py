"""Creates the sample Delta Lake and Apache Iceberg tables from the sample Parquet files.

Needs: pip install deltalake 'pyiceberg[sql-sqlite,pyarrow]'
Run from this folder: python generate-lake-tables.py
"""
import shutil
from pathlib import Path

import pyarrow.compute as pc
import pyarrow.parquet as pq
from deltalake import write_deltalake
from pyiceberg.catalog.sql import SqlCatalog

here = Path(__file__).resolve().parent
data = here.parent

# Delta Lake: products, then a second commit raising Electronics prices by 10% (readers must see version 1)
delta = here / "products_delta"
shutil.rmtree(delta, ignore_errors=True)
products = pq.read_table(data / "products.parquet")
write_deltalake(str(delta), products)
raised = products.set_column(
    products.schema.get_field_index("list_price"), "list_price",
    pc.if_else(pc.equal(products["category"], "Electronics"),
               pc.cast(pc.multiply(products["list_price"], 1.1), products.schema.field("list_price").type),
               products["list_price"]))
write_deltalake(str(delta), raised, mode="overwrite")

# Apache Iceberg: customers in a local SQL catalog (warehouse/sales/customers)
warehouse = here / "iceberg_warehouse"
shutil.rmtree(warehouse, ignore_errors=True)
warehouse.mkdir()
catalog = SqlCatalog("local", uri=f"sqlite:///{warehouse}/catalog.db", warehouse=f"file://{warehouse}")
catalog.create_namespace("sales")
customers = pq.read_table(data / "customers.parquet")
table = catalog.create_table("sales.customers", schema=customers.schema)
table.append(customers)
print("delta:", delta, "| iceberg:", table.metadata_location)
