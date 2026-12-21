from dataclasses import dataclass
from pathlib import Path

import ladybug as lb


@dataclass(frozen=True)
class Run:
    time_ms: float
    rows: list


class CypherEngine:
    def __init__(
        self, 
        database: Path, 
        threads: int, 
        extension: Path | None = None,
        from_parquet_dir: bool = False
    ) -> None:
        db_name = ":memory:" if from_parquet_dir else str(database)
        self.db = lb.Database(db_name, max_num_threads=threads)

        try:
            self.conn = lb.Connection(self.db)
            if from_parquet_dir:
                self.conn.execute(f"IMPORT DATABASE '{str(database)}'")

            if extension is not None:
                self.conn.execute(f"LOAD EXTENSION '{extension}'")
        
        except Exception:
            self.db.close()
            raise

    def __enter__(self) -> "CypherEngine":
        return self

    def run(self, query: str) -> Run:
        result = self.conn.execute(query)
        rows = []
        while result.has_next():
            rows.append(result.get_next())

        return Run(result.get_execution_time(), rows)

    def close(self) -> None:
        self.conn.close()
        self.db.close()

    def __exit__(self, exc_type, exc_value, traceback) -> None:
        self.close()
