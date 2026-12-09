import statistics
import csv
from dataclasses import dataclass
from functools import cached_property
from pathlib import Path

from query import Query
from engines import CypherEngine


@dataclass(frozen=True)
class Profile:
    times_ms: list[float]
    records: list[int]


def _profile_query(
    engine: CypherEngine, 
    query: str, 
    warmups: int,
    measures: int
) -> Profile:
    # Primero realiza n-rondas de warmup
    for _ in range(warmups):
        engine.run(query)

    times = []
    records = []
    for _ in range(measures):
        runs = engine.run(query)
        times.append(runs.time_ms)
        records.append(len(runs.rows))

    return Profile(times, records)


@dataclass(frozen=True)
class Benchmark:
    query_name: str
    records: int
    times_ms: list[float]

    @cached_property
    def median_ms(self)-> float:
        return statistics.median(self.times_ms)

    @cached_property
    def mean_ms(self) -> float:
        return statistics.mean(self.times_ms)

    @cached_property
    def min_ms(self) -> float:
        return min(self.times_ms)

    @cached_property
    def max_ms(self) -> float:
        return max(self.times_ms)
    
    @cached_property
    def stdev_ms(self) -> float:
        return statistics.stdev(self.times_ms) if len(self.times_ms) > 1 else 0.0

    @cached_property
    def to_csv_entry(self) -> dict:
        return {
            "query_name": self.query_name,
            "records_produced": self.records,
            "runs": len(self.times_ms),
            "mean_ms": self.mean_ms,
            "median_ms": self.median_ms,
            "stdev_ms": self.stdev_ms,
            "min_ms": self.min_ms,
            "max_ms": self.max_ms,
            "times_ms": ";".join(map(str, self.times_ms))
        }


def benchmark_query(
    engine: CypherEngine, 
    query: Query, 
    warmups: int, 
    measures: int
) -> Benchmark:
    """Produce resultados de benchmark """
    profile = _profile_query(engine, query.text, warmups, measures)
    records = set(profile.records)
    if len(records) > 1:
        raise ValueError(
            f"{query.name} no es comparable: produce diferentes resultados"
        )

    return Benchmark(query.name, records.pop(), profile.times_ms)


def write_summary_csv(benchmarks: list[Benchmark], output: Path) -> None:
    """Escribe resultados del benchmark sobre un archivo csv, si no existe lo crea
    y si ya existía los agrega al final de los resultados anteriores
    """
    csv_rows = []
    for benchmark in benchmarks:
        csv_rows.append(benchmark.to_csv_entry)

    with open(output, mode="a", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=list(csv_rows[0]))
        if file.tell() == 0:
            writer.writeheader()
            
        writer.writerows(csv_rows)
