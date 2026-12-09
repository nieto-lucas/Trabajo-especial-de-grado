from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Query:
    name: str
    text: str


def load_queries(queries_dir: Path, pattern: str) -> list[Query]:
    queries = [
        Query(file.stem, file.read_text())
        for file in sorted(Path(queries_dir).glob(pattern))
    ]
    if not queries:
        raise ValueError(f"No se encontraron archivos {pattern} en {queries_dir}")

    return queries
