#!/usr/bin/env bash
# 默认运行 最小实验矩阵；参数原样传给 suite.py。
# 例如：sudo bash run.sh --repeats 3
set -euo pipefail
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 "$script_dir/suite.py" "$@"
