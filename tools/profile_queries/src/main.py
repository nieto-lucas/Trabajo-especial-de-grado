import os
import argparse
from pathlib import Path

from query import load_queries
from engines import CypherEngine
from report import write_summary_csv, benchmark_query


def parse_arguments() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("queries_dir", type=Path)
    parser.add_argument("--extension", type=Path, default=None)
    parser.add_argument("--warmups", type=int, default=1)
    parser.add_argument("--measures", type=int, default=5)
    parser.add_argument("--database", type=Path, required=True)
    parser.add_argument("--output-name", type=str, default=None)
    parser.add_argument("--export-dir", type=Path, default=Path("../reports"))
    parser.add_argument("--threads", type=int, 
                        default=os.process_cpu_count() or 1)
    parser.add_argument("--from-parquet-dir", type=bool, default=False)
    
    return parser.parse_args()


def main() -> None:
    args = parse_arguments()
    queries = load_queries(args.queries_dir, "*.cypher")
    if not queries:
        raise ValueError(
            f"No se encontraron archivos .cypher en {args.queries_dir}"
        )

    output_name = args.output_name
    if args.output_name is None:
        output_name = args.queries_dir.stem + ".csv"

    args.export_dir.mkdir(parents=True, exist_ok=True)
    output = args.export_dir / output_name
    
    print(
        f"Threads: {args.threads}\n"
        f"Database: {args.database}\n" 
        f"Queries: {len(queries)}\n"
        f"Warmups: {args.warmups}\n"
        f"Measures: {args.measures}"
    )
    if args.extension is not None:
        print(f"Extensión: {args.extension}")
    
    print()
    with CypherEngine(
        args.database, 
        args.threads,
        args.extension, 
        args.from_parquet_dir
    ) as engine:
        
        benchmarks = []
        for i, query in enumerate(queries, start=1):
            print(f"[{i}/{len(queries)}] Benchmarking {query.name} ...")
            benchmark = benchmark_query(
                engine,
                query,
                warmups=args.warmups,
                measures=args.measures,
            )
            benchmarks.append(benchmark)
            print(
                f"  Records: {benchmark.records} | "
                f"Mean: {benchmark.mean_ms:.3f} ms | "
                f"Median: {benchmark.median_ms:.3f} ms | "
                f"Min: {benchmark.min_ms:.3f} ms | "
                f"Max: {benchmark.max_ms:.3f} ms"
            )

        write_summary_csv(benchmarks, output)
        print(f"\nResultados exportados a: {output}")


if __name__ == "__main__":
    main()
