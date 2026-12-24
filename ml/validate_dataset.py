import argparse
import csv
import sys
from pathlib import Path


EXPECTED_COLUMNS = ("text", "label", "language", "source", "synthetic")
VALID_LABELS = {"scam", "promotion", "genuine"}
VALID_LANGUAGES = {"english", "hindi", "hinglish"}
VALID_SYNTHETIC_VALUES = {"true", "false", "yes", "no"}
DEFAULT_DATASET = Path(__file__).resolve().parent / "data" / "messages.csv"


def validate_dataset(path: Path) -> list[str]:
    errors = []

    try:
        with path.open("r", encoding="utf-8-sig", newline="") as dataset_file:
            reader = csv.reader(dataset_file)
            try:
                header = next(reader)
            except StopIteration:
                return ["CSV is empty; expected header: " + ",".join(EXPECTED_COLUMNS)]

            if tuple(header) != EXPECTED_COLUMNS:
                return [
                    "Header must be exactly: " + ",".join(EXPECTED_COLUMNS)
                ]

            for line_number, row in enumerate(reader, start=2):
                if not row:
                    continue
                if len(row) != len(EXPECTED_COLUMNS):
                    errors.append(
                        f"Line {line_number}: expected {len(EXPECTED_COLUMNS)} columns, "
                        f"found {len(row)}"
                    )
                    continue

                text, label, language, source, synthetic = (
                    value.strip() for value in row
                )
                if not text:
                    errors.append(f"Line {line_number}: text must not be empty")
                if label.lower() not in VALID_LABELS:
                    errors.append(
                        f"Line {line_number}: label must be one of "
                        f"{', '.join(sorted(VALID_LABELS))}"
                    )
                if language.lower() not in VALID_LANGUAGES:
                    errors.append(
                        f"Line {line_number}: language must be one of "
                        f"{', '.join(sorted(VALID_LANGUAGES))}"
                    )
                if not source:
                    errors.append(f"Line {line_number}: source must not be empty")
                if synthetic.lower() not in VALID_SYNTHETIC_VALUES:
                    errors.append(
                        f"Line {line_number}: synthetic must be true, false, yes, or no"
                    )
    except OSError as error:
        return [f"Could not read {path}: {error}"]
    except UnicodeDecodeError as error:
        return [f"{path} is not valid UTF-8: {error}"]
    except csv.Error as error:
        return [f"Could not parse {path} as CSV: {error}"]

    return errors


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Validate the DeceptiGuard message dataset CSV schema."
    )
    parser.add_argument(
        "csv_path",
        nargs="?",
        type=Path,
        default=DEFAULT_DATASET,
        help=f"CSV to validate (default: {DEFAULT_DATASET})",
    )
    args = parser.parse_args()

    errors = validate_dataset(args.csv_path)
    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1

    print(f"Valid dataset schema: {args.csv_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
