"""ピアノ譜面・視線ログCSVファイルの検証・分析スクリプト

指定した実験条件 (condition) および曲 (song_name) について、
水平視線座標 (gaze_norm_x) を用いて「カラーバー」と「楽譜」を
それぞれどのくらいの割合 (%) で見ているかを集計します（gaze_norm_y は対象外）。

あわせて、末尾の欠損行・非FRAME行・無効視線 (gaze_valid != 1) の除外、
およびログが正常に記録されているかの基本チェックを行います。

【使い方 (CLI)】
  python analyze_gaze.py logs/Sub00_COMPARISON_20261127_155102.csv --condition PROPOSED --song "きらきら星 (Kirakira)"
  python analyze_gaze.py logs/Sub00_COMPARISON_20261127_155547.csv --condition COMPARISON --song "きらきら星 (Kirakira)" --hist
  python analyze_gaze.py logs/*.csv --condition PROPOSED --song "練習曲1 (Ex1)"

※ 引数を省略した場合は、下記の「基本設定」の値を使って実行されます。
"""

from __future__ import annotations

import argparse
import csv
import glob
import math
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

import pandas as pd


# ==============================================================================
# 基本設定（エディタ上で直接書き換えて実行する場合に編集してください）
# ==============================================================================
DEFAULT_CSV_PATHS = ["logs/Sub00_COMPARISON_20261127_155102.csv"]
DEFAULT_CONDITION = "PROPOSED"              # 例: "COMPARISON", "PROPOSED" (全条件なら None)
DEFAULT_SONG_NAME = "きらきら星 (Kirakira)"  # 例: "きらきら星 (Kirakira)", "練習曲1 (Ex1)" など

# 画面レイアウト計算の基準（ImageNotePianoRoll.java の設定に基づく初期値）
# 実際のモニター解像度やマージンに合わせて下の SONG_X_RANGES を直接調整してください。
# 88鍵盤 (MIDI 21..108)、基準画面幅 1920px、楽譜幅 480px、余白 12〜15px を想定した初期値です。
SONG_X_RANGES: dict[str, dict[str, tuple[float, float]]] = {
    "きらきら星 (Kirakira)": {
        # MIDI 60..69 -> (60-21)/88 = 0.4432 .. (69-21+1)/88 = 0.5568
        # 楽譜はその左側 480px (gap ~12-15px)
        "score": (0.185, 0.437),
        "colorbar": (0.443, 0.557),
    },
    "練習曲1 (Ex1)": {
        # MIDI 57..76 -> 36/88 .. 56/88
        "score": (0.151, 0.403),
        "colorbar": (0.409, 0.636),
    },
    "練習曲2 (Ex2)": {
        # MIDI 64..81 -> 43/88 .. 61/88
        "score": (0.231, 0.482),
        "colorbar": (0.489, 0.693),
    },
    "練習曲3 (Ex3)": {
        # MIDI 68..88 -> 47/88 .. 68/88
        "score": (0.276, 0.528),
        "colorbar": (0.534, 0.773),
    },
    "練習曲4 (Ex4)": {
        # MIDI 68..84 -> 47/88 .. 64/88
        "score": (0.276, 0.528),
        "colorbar": (0.534, 0.727),
    },
    "練習曲5 (Ex5)": {
        # MIDI 60..77 -> 39/88 .. 57/88
        "score": (0.185, 0.437),
        "colorbar": (0.443, 0.648),
    },
    "練習曲6 (Ex6)": {
        # MIDI 68..86 -> 47/88 .. 66/88
        "score": (0.276, 0.528),
        "colorbar": (0.534, 0.750),
    },
    # 左手モード用（song_name が同名の場合は上書き・別名登録して使い分けてください）
    "きらきら星_左手 (Kirakira Left)": {
        # MIDI 43..53 -> 22/88 .. 33/88
        "score": (0.005, 0.244),
        "colorbar": (0.250, 0.375),
    },
}

# 必須カラム（GazeReceiver.java 出力仕様）
REQUIRED_BASE_COLUMNS = {
    "timestamp_ms",
    "condition",
    "event_type",
    "gaze_norm_x",
    "gaze_valid",
}
VALID_CONDITIONS = {"COMPARISON", "PROPOSED"}


@dataclass
class LoadStats:
    file_path: Path
    total_data_rows: int
    malformed_rows: int
    malformed_tail_rows: int
    numeric_error_rows: int
    has_song_name_col: bool
    has_phase_col: bool


@dataclass
class RegionStats:
    frame_count: int
    score_count: int
    colorbar_count: int
    other_in_screen_count: int
    other_out_screen_count: int
    out_of_screen_count: int
    score_pct: float
    colorbar_pct: float
    other_pct: float
    score_vs_colorbar_score_pct: float | None
    score_vs_colorbar_colorbar_pct: float | None

    @property
    def other_count(self) -> int:
        return self.other_in_screen_count + self.other_out_screen_count


@dataclass
class HideRateGroupResult:
    colorbar_hide_rate: float | None
    stats: RegionStats


@dataclass
class AnalysisResult:
    file_label: str
    condition: str | None
    song_name: str | None
    score_range: tuple[float, float]
    colorbar_range: tuple[float, float]
    # ログ全体のサマリ
    total_data_rows: int
    clean_rows: int
    excluded_malformed_rows: int
    excluded_non_frame_rows: int
    non_frame_breakdown: dict[str, int]
    frame_rows_all: int
    # 条件・曲で絞り込んだ後のサマリ
    target_frame_rows: int
    excluded_invalid_gaze_rows: int
    valid_target_frames: int
    gaze_valid_rate_pct: float
    # 時系列・品質チェック
    duration_sec: float | None
    median_dt_ms: float | None
    estimated_hz: float | None
    non_monotonic_timestamps: int
    x_min: float | None
    x_median: float | None
    x_max: float | None
    x_std: float | None
    out_of_screen_count: int
    warnings: list[str]
    # 視線割合集計（全体 & colorbar_hide_rate別）
    score_count: int
    colorbar_count: int
    other_in_screen_count: int
    other_out_screen_count: int
    score_pct: float
    colorbar_pct: float
    other_pct: float
    score_vs_colorbar_score_pct: float | None
    score_vs_colorbar_colorbar_pct: float | None
    has_hide_rate_col: bool
    hide_rate_results: list[HideRateGroupResult]


def validate_ranges(
    score_range: tuple[float, float],
    colorbar_range: tuple[float, float],
) -> None:
    """score と colorbar のX座標範囲が妥当かつ重複していないか検証する。"""
    s_min, s_max = score_range
    c_min, c_max = colorbar_range
    if not (s_min < s_max):
        raise ValueError(f"楽譜のX範囲が不正です: {score_range}")
    if not (c_min < c_max):
        raise ValueError(f"カラーバーのX範囲が不正です: {colorbar_range}")
    # 境界の一致のみは許容（判定側で半開区間/明示順で扱う）し、真の重なりをエラーにする
    if max(s_min, c_min) < min(s_max, c_max):
        raise ValueError(
            f"楽譜範囲 {score_range} とカラーバー範囲 {colorbar_range} が重複しています。"
        )


def load_and_clean_csv(csv_path: Path) -> tuple[pd.DataFrame, LoadStats]:
    """CSVを読み込み、末尾の欠損行・列数不一致・必須項目欠損を安全に除外する。"""
    if not csv_path.exists():
        raise FileNotFoundError(f"CSVファイルが見つかりません: {csv_path}")

    with csv_path.open("r", encoding="utf-8-sig", newline="", errors="replace") as f:
        reader = csv.reader(f)
        try:
            header = next(reader)
        except StopIteration as exc:
            raise ValueError(f"CSVが空です: {csv_path}") from exc

        header = [h.strip() for h in header]
        missing_cols = REQUIRED_BASE_COLUMNS - set(header)
        if missing_cols:
            raise ValueError(
                f"必須カラムが不足しています ({csv_path.name}): {sorted(missing_cols)}"
            )

        expected_ncols = len(header)
        has_song_name_col = "song_name" in header
        has_phase_col = "phase" in header

        raw_rows = list(reader)

    total_data_rows = len(raw_rows)
    valid_records: list[dict[str, str]] = []
    malformed_indices: list[int] = []

    for idx, row in enumerate(raw_rows):
        # 列数がヘッダと一致しない行（末尾の書き込み途中行など）を除外
        if len(row) != expected_ncols:
            malformed_indices.append(idx)
            continue

        rec = dict(zip(header, (cell.strip() for cell in row)))

        # 最低限必要な文字列項目が空の行を除外
        if (
            not rec["timestamp_ms"]
            or not rec["condition"]
            or not rec["event_type"]
        ):
            malformed_indices.append(idx)
            continue

        valid_records.append(rec)

    # 末尾から連続して欠損していた行数をカウント（典型的な強制終了時の不完全行）
    malformed_set = set(malformed_indices)
    malformed_tail_rows = 0
    for idx in range(total_data_rows - 1, -1, -1):
        if idx in malformed_set:
            malformed_tail_rows += 1
        else:
            break

    df = pd.DataFrame(valid_records, columns=header)
    if df.empty:
        return df, LoadStats(
            file_path=csv_path,
            total_data_rows=total_data_rows,
            malformed_rows=len(malformed_indices),
            malformed_tail_rows=malformed_tail_rows,
            numeric_error_rows=0,
            has_song_name_col=has_song_name_col,
            has_phase_col=has_phase_col,
        )

    # 数値列を安全に変換（変換不能な行は除外対象として記録）
    df["timestamp_ms"] = pd.to_numeric(df["timestamp_ms"], errors="coerce")
    df["gaze_norm_x"] = pd.to_numeric(df["gaze_norm_x"], errors="coerce")
    df["gaze_valid"] = pd.to_numeric(df["gaze_valid"], errors="coerce")
    if "gaze_norm_y" in df.columns:
        df["gaze_norm_y"] = pd.to_numeric(df["gaze_norm_y"], errors="coerce")
    if "colorbar_hide_rate" in df.columns:
        df["colorbar_hide_rate"] = pd.to_numeric(df["colorbar_hide_rate"], errors="coerce")

    bad_ts = df["timestamp_ms"].isna()
    numeric_error_rows = int(bad_ts.sum())
    if numeric_error_rows > 0:
        df = df[~bad_ts].copy()

    stats = LoadStats(
        file_path=csv_path,
        total_data_rows=total_data_rows,
        malformed_rows=len(malformed_indices) + numeric_error_rows,
        malformed_tail_rows=malformed_tail_rows,
        numeric_error_rows=numeric_error_rows,
        has_song_name_col=has_song_name_col,
        has_phase_col=has_phase_col,
    )
    return df, stats


def resolve_song_ranges(
    song_name: str | None,
    score_override: tuple[float, float] | None,
    colorbar_override: tuple[float, float] | None,
) -> tuple[tuple[float, float], tuple[float, float]]:
    """曲名に対応するX座標範囲を取得する（CLI上書きがあれば優先）。"""
    if score_override is not None and colorbar_override is not None:
        validate_ranges(score_override, colorbar_override)
        return score_override, colorbar_override

    if song_name is None:
        raise ValueError(
            "曲名 (--song) が未指定のためX座標範囲を決定できません。"
            "--song を指定するか、--score-range と --colorbar-range を両方指定してください。"
        )

    if song_name not in SONG_X_RANGES:
        available = ", ".join(SONG_X_RANGES.keys())
        raise ValueError(
            f"曲名 '{song_name}' が SONG_X_RANGES に登録されていません。\n"
            f"登録済みの曲名: {available}\n"
            "または --score-range / --colorbar-range で範囲を直接指定してください。"
        )

    cfg = SONG_X_RANGES[song_name]
    s_range = score_override if score_override is not None else cfg["score"]
    c_range = colorbar_override if colorbar_override is not None else cfg["colorbar"]
    validate_ranges(s_range, c_range)
    return s_range, c_range


def _match_condition(df: pd.DataFrame, condition: str | None) -> pd.Series:
    if condition is None:
        return pd.Series(True, index=df.index)
    return df["condition"].astype(str).str.upper() == condition.strip().upper()


def _match_song(df: pd.DataFrame, song_name: str | None) -> pd.Series:
    if song_name is None:
        return pd.Series(True, index=df.index)
    if "song_name" not in df.columns:
        return pd.Series(False, index=df.index)
    return df["song_name"].astype(str).str.strip() == song_name.strip()


def summarize_gaze_regions(
    gx: pd.Series,
    score_range: tuple[float, float],
    colorbar_range: tuple[float, float],
) -> RegionStats:
    """gaze_norm_x のシリーズから楽譜・カラーバー・その他の件数と割合(%)を計算する。"""
    n = len(gx)
    if n == 0:
        return RegionStats(
            frame_count=0,
            score_count=0,
            colorbar_count=0,
            other_in_screen_count=0,
            other_out_screen_count=0,
            out_of_screen_count=0,
            score_pct=0.0,
            colorbar_pct=0.0,
            other_pct=0.0,
            score_vs_colorbar_score_pct=None,
            score_vs_colorbar_colorbar_pct=None,
        )

    s_min, s_max = score_range
    c_min, c_max = colorbar_range

    in_score = (gx >= s_min) & (gx <= s_max)
    # 境界点が一致した場合に二重カウントしないよう ~in_score を明示
    in_colorbar = (~in_score) & (gx >= c_min) & (gx <= c_max)
    out_screen = (gx < 0.0) | (gx > 1.0)
    other_out_screen = (~in_score) & (~in_colorbar) & out_screen
    other_in_screen = (~in_score) & (~in_colorbar) & (~out_screen)

    score_count = int(in_score.sum())
    colorbar_count = int(in_colorbar.sum())
    other_in_screen_count = int(other_in_screen.sum())
    other_out_screen_count = int(other_out_screen.sum())
    out_of_screen_count = int(out_screen.sum())

    score_pct = score_count / n * 100.0
    colorbar_pct = colorbar_count / n * 100.0
    other_pct = (other_in_screen_count + other_out_screen_count) / n * 100.0

    sc_sum = score_count + colorbar_count
    score_vs_colorbar_score_pct = (score_count / sc_sum * 100.0) if sc_sum > 0 else None
    score_vs_colorbar_colorbar_pct = (colorbar_count / sc_sum * 100.0) if sc_sum > 0 else None

    return RegionStats(
        frame_count=n,
        score_count=score_count,
        colorbar_count=colorbar_count,
        other_in_screen_count=other_in_screen_count,
        other_out_screen_count=other_out_screen_count,
        out_of_screen_count=out_of_screen_count,
        score_pct=score_pct,
        colorbar_pct=colorbar_pct,
        other_pct=other_pct,
        score_vs_colorbar_score_pct=score_vs_colorbar_score_pct,
        score_vs_colorbar_colorbar_pct=score_vs_colorbar_colorbar_pct,
    )


def analyze_dataframe(
    df: pd.DataFrame,
    load_stats_list: list[LoadStats],
    file_label: str,
    condition: str | None,
    song_name: str | None,
    score_range: tuple[float, float],
    colorbar_range: tuple[float, float],
) -> tuple[AnalysisResult, pd.DataFrame]:
    """クレンジング済みDataFrameに対して検証チェックと視線割合集計を行う。"""
    validate_ranges(score_range, colorbar_range)

    total_data_rows = sum(s.total_data_rows for s in load_stats_list)
    malformed_rows = sum(s.malformed_rows for s in load_stats_list)
    clean_rows = len(df)
    warnings: list[str] = []

    if malformed_rows > 0:
        tail_total = sum(s.malformed_tail_rows for s in load_stats_list)
        warnings.append(
            f"破損・欠損行を {malformed_rows} 件除外しました（うち末尾欠損 {tail_total} 件）。"
        )

    if any(not s.has_song_name_col for s in load_stats_list):
        warnings.append(
            "一部のCSVに 'song_name' 列がありません（旧形式ログ）。曲指定での抽出対象外になります。"
        )

    if df.empty:
        warnings.append("有効なデータ行が0件です。")
        empty_res = AnalysisResult(
            file_label=file_label,
            condition=condition,
            song_name=song_name,
            score_range=score_range,
            colorbar_range=colorbar_range,
            total_data_rows=total_data_rows,
            clean_rows=0,
            excluded_malformed_rows=malformed_rows,
            excluded_non_frame_rows=0,
            non_frame_breakdown={},
            frame_rows_all=0,
            target_frame_rows=0,
            excluded_invalid_gaze_rows=0,
            valid_target_frames=0,
            gaze_valid_rate_pct=0.0,
            duration_sec=None,
            median_dt_ms=None,
            estimated_hz=None,
            non_monotonic_timestamps=0,
            x_min=None,
            x_median=None,
            x_max=None,
            x_std=None,
            out_of_screen_count=0,
            warnings=warnings,
            score_count=0,
            colorbar_count=0,
            other_in_screen_count=0,
            other_out_screen_count=0,
            score_pct=0.0,
            colorbar_pct=0.0,
            other_pct=0.0,
            score_vs_colorbar_score_pct=None,
            score_vs_colorbar_colorbar_pct=None,
            has_hide_rate_col="colorbar_hide_rate" in df.columns,
            hide_rate_results=[],
        )
        return empty_res, df

    # 未知の condition 値（例: 途中で切れた文字列など）をチェック
    observed_conds = set(df["condition"].dropna().astype(str).str.upper().unique())
    unknown_conds = observed_conds - VALID_CONDITIONS
    if unknown_conds:
        warnings.append(f"想定外の condition 値が含まれています: {sorted(unknown_conds)}")

    # 非FRAME行の除外
    is_frame = df["event_type"].astype(str).str.upper() == "FRAME"
    non_frame_df = df[~is_frame]
    excluded_non_frame_rows = len(non_frame_df)
    non_frame_breakdown = (
        non_frame_df["event_type"].astype(str).value_counts().to_dict()
        if excluded_non_frame_rows > 0
        else {}
    )
    frame_df = df[is_frame].copy()

    # condition / song_name でフィルタリング
    cond_mask = _match_condition(frame_df, condition)
    song_mask = _match_song(frame_df, song_name)
    target_frames = frame_df[cond_mask & song_mask].copy()
    target_frame_rows = len(target_frames)

    if target_frame_rows == 0:
        warnings.append(
            f"条件 (condition={condition}, song_name={song_name}) に一致する FRAME 行がありません。"
        )

    # 無効視線 (gaze_valid != 1 または gaze_norm_x 欠損/NaN) の除外
    valid_mask = (
        (target_frames["gaze_valid"] == 1)
        & target_frames["gaze_norm_x"].notna()
        & target_frames["gaze_norm_x"].map(math.isfinite)
    )
    valid_frames = target_frames[valid_mask].copy()
    valid_target_frames = len(valid_frames)
    excluded_invalid_gaze_rows = target_frame_rows - valid_target_frames
    gaze_valid_rate_pct = (
        (valid_target_frames / target_frame_rows * 100.0) if target_frame_rows > 0 else 0.0
    )

    if target_frame_rows > 0 and valid_target_frames == 0:
        warnings.append(
            "有効視線 (gaze_valid == 1) が0件です。視線計測機器が未接続・未キャリブレーションの可能性があります。"
        )
    elif target_frame_rows > 0 and gaze_valid_rate_pct < 70.0:
        warnings.append(
            f"視線有効率が低めです ({gaze_valid_rate_pct:.1f}%)。瞬き・トラッキングロストが多い可能性があります。"
        )

    # 時系列チェック（ファイル内単調性・間隔）
    duration_sec: float | None = None
    median_dt_ms: float | None = None
    estimated_hz: float | None = None
    non_monotonic_timestamps = 0

    if target_frame_rows >= 2:
        # 複数ファイル結合時はファイル単位の順序を壊さないためソースファイルごとに確認
        if "_source_file" in target_frames.columns:
            dts = []
            dur_sum = 0.0
            for _, grp in target_frames.groupby("_source_file", sort=False):
                ts = grp["timestamp_ms"]
                diff = ts.diff().dropna()
                non_monotonic_timestamps += int((diff < 0).sum())
                pos_diff = diff[diff > 0]
                if not pos_diff.empty:
                    dts.append(pos_diff)
                if len(ts) >= 2:
                    dur_sum += max(0.0, float(ts.iloc[-1] - ts.iloc[0]) / 1000.0)
            duration_sec = dur_sum
            all_dt = pd.concat(dts) if dts else pd.Series(dtype=float)
        else:
            ts = target_frames["timestamp_ms"]
            diff = ts.diff().dropna()
            non_monotonic_timestamps = int((diff < 0).sum())
            all_dt = diff[diff > 0]
            duration_sec = max(0.0, float(ts.iloc[-1] - ts.iloc[0]) / 1000.0)

        if not all_dt.empty:
            median_dt_ms = float(all_dt.median())
            if median_dt_ms > 0:
                estimated_hz = 1000.0 / median_dt_ms

    if non_monotonic_timestamps > 0:
        warnings.append(
            f"timestamp_ms が逆行している箇所が {non_monotonic_timestamps} 件あります。"
        )

    # 座標統計と領域分類（gaze_norm_x のみ使用）
    has_hide_rate_col = "colorbar_hide_rate" in valid_frames.columns
    hide_rate_results: list[HideRateGroupResult] = []

    if valid_target_frames > 0:
        gx = valid_frames["gaze_norm_x"]
        x_min = float(gx.min())
        x_median = float(gx.median())
        x_max = float(gx.max())
        x_std = float(gx.std(ddof=0))

        if x_std < 1e-4:
            warnings.append(
                f"gaze_norm_x の標準偏差がほぼ0 ({x_std:.6f}) です。座標が固定値になっている可能性があります。"
            )

        overall_stats = summarize_gaze_regions(gx, score_range, colorbar_range)

        if has_hide_rate_col:
            grouped = valid_frames.groupby("colorbar_hide_rate", dropna=False, sort=True)
            for hide_rate_val, grp in grouped:
                rate_float = None if pd.isna(hide_rate_val) else float(hide_rate_val)
                grp_stats = summarize_gaze_regions(grp["gaze_norm_x"], score_range, colorbar_range)
                hide_rate_results.append(
                    HideRateGroupResult(colorbar_hide_rate=rate_float, stats=grp_stats)
                )
    else:
        x_min = x_median = x_max = x_std = None
        overall_stats = summarize_gaze_regions(
            pd.Series(dtype=float), score_range, colorbar_range
        )

    result = AnalysisResult(
        file_label=file_label,
        condition=condition,
        song_name=song_name,
        score_range=score_range,
        colorbar_range=colorbar_range,
        total_data_rows=total_data_rows,
        clean_rows=clean_rows,
        excluded_malformed_rows=malformed_rows,
        excluded_non_frame_rows=excluded_non_frame_rows,
        non_frame_breakdown=non_frame_breakdown,
        frame_rows_all=len(frame_df),
        target_frame_rows=target_frame_rows,
        excluded_invalid_gaze_rows=excluded_invalid_gaze_rows,
        valid_target_frames=valid_target_frames,
        gaze_valid_rate_pct=gaze_valid_rate_pct,
        duration_sec=duration_sec,
        median_dt_ms=median_dt_ms,
        estimated_hz=estimated_hz,
        non_monotonic_timestamps=non_monotonic_timestamps,
        x_min=x_min,
        x_median=x_median,
        x_max=x_max,
        x_std=x_std,
        out_of_screen_count=overall_stats.out_of_screen_count,
        warnings=warnings,
        score_count=overall_stats.score_count,
        colorbar_count=overall_stats.colorbar_count,
        other_in_screen_count=overall_stats.other_in_screen_count,
        other_out_screen_count=overall_stats.other_out_screen_count,
        score_pct=overall_stats.score_pct,
        colorbar_pct=overall_stats.colorbar_pct,
        other_pct=overall_stats.other_pct,
        score_vs_colorbar_score_pct=overall_stats.score_vs_colorbar_score_pct,
        score_vs_colorbar_colorbar_pct=overall_stats.score_vs_colorbar_colorbar_pct,
        has_hide_rate_col=has_hide_rate_col,
        hide_rate_results=hide_rate_results,
    )
    return result, valid_frames


def print_overview_by_condition_and_song(df: pd.DataFrame) -> None:
    """CSV内に含まれる condition × song_name の内訳一覧を表示する。"""
    if df.empty:
        return
    frame_df = df[df["event_type"].astype(str).str.upper() == "FRAME"].copy()
    if frame_df.empty:
        return

    song_col = "song_name" if "song_name" in frame_df.columns else None
    if song_col is None:
        frame_df["_song"] = "(song_name列なし)"
    else:
        frame_df["_song"] = frame_df["song_name"].fillna("(欠損)")

    print("【CSV内の condition × song_name 別 FRAME 内訳】")
    grouped = frame_df.groupby(["condition", "_song"], dropna=False)
    for (cond, sname), grp in grouped:
        total_f = len(grp)
        valid_f = int(((grp["gaze_valid"] == 1) & grp["gaze_norm_x"].notna()).sum())
        rate = (valid_f / total_f * 100.0) if total_f > 0 else 0.0
        print(f"  - condition={cond:<10} | song={sname:<24} | FRAME={total_f:5d} | 有効={valid_f:5d} ({rate:5.1f}%)")
    print()


def print_report(res: AnalysisResult, valid_frames: pd.DataFrame, show_hist: bool = False) -> None:
    """検証結果と視線割合の集計レポートを見やすく出力する。"""
    print("=" * 72)
    print(f"分析対象ファイル : {res.file_label}")
    print(f"指定 condition   : {res.condition if res.condition else '(全て)'}")
    print(f"指定 song_name   : {res.song_name if res.song_name else '(全て)'}")
    print(f"楽譜 X範囲       : [{res.score_range[0]:.3f}, {res.score_range[1]:.3f}]")
    print(f"カラーバー X範囲 : [{res.colorbar_range[0]:.3f}, {res.colorbar_range[1]:.3f}]")
    print("-" * 72)

    print("【1. ログ基本チェック & クレンジング結果】")
    print(f"  生データ行数（ヘッダ除く） : {res.total_data_rows}")
    print(f"  除外：破損・末尾欠損行     : {res.excluded_malformed_rows}")
    print(f"  除外：非FRAME行            : {res.excluded_non_frame_rows}"
          + (f" {res.non_frame_breakdown}" if res.non_frame_breakdown else ""))
    print(f"  全FRAME行数                : {res.frame_rows_all}")
    print(f"  対象条件・曲のFRAME行数    : {res.target_frame_rows}")
    print(f"  除外：無効視線 (valid!=1)  : {res.excluded_invalid_gaze_rows}")
    print(f"  分析対象 有効FRAME行数     : {res.valid_target_frames} (視線有効率: {res.gaze_valid_rate_pct:.1f}%)")

    if res.duration_sec is not None and res.median_dt_ms is not None:
        hz_str = f"{res.estimated_hz:.1f} Hz" if res.estimated_hz else "N/A"
        print(f"  計測時間 / サンプリング    : {res.duration_sec:.1f} 秒 / 中央値 {res.median_dt_ms:.1f} ms ({hz_str})")
    if res.x_min is not None:
        print(
            f"  gaze_norm_x 統計           : min={res.x_min:.4f}, median={res.x_median:.4f}, "
            f"max={res.x_max:.4f}, std={res.x_std:.4f}"
        )
        print(f"  画面外 (<0.0 or >1.0) 件数 : {res.out_of_screen_count}")

    if res.warnings:
        print("  [注意・警告]")
        for w in res.warnings:
            print(f"    ! {w}")
    else:
        print("  [判定] 基本チェック問題なし")

    print("-" * 72)
    print("【2. 視線割合 (%) 集計結果（gaze_norm_x ベース）】")
    if res.valid_target_frames == 0:
        print("  有効な視線データがないため集計できません。")
    else:
        other_total = res.other_in_screen_count + res.other_out_screen_count
        print(f"  楽譜 (Score)       : {res.score_pct:6.2f}%  ({res.score_count:5d} / {res.valid_target_frames})")
        print(f"  カラーバー (Bar)   : {res.colorbar_pct:6.2f}%  ({res.colorbar_count:5d} / {res.valid_target_frames})")
        print(
            f"  その他 (Other)     : {res.other_pct:6.2f}%  ({other_total:5d} / {res.valid_target_frames}) "
            f"[画面内={res.other_in_screen_count}, 画面外={res.other_out_screen_count}]"
        )
        if res.score_vs_colorbar_score_pct is not None and res.score_vs_colorbar_colorbar_pct is not None:
            print(
                f"  (参考) 楽譜 vs カラーバーのみを100%とした比率: "
                f"楽譜 {res.score_vs_colorbar_score_pct:.2f}% / カラーバー {res.score_vs_colorbar_colorbar_pct:.2f}%"
            )

    print("-" * 72)
    print("【3. colorbar_hide_rate ごとの視線割合 (%) 一覧】")
    if res.valid_target_frames == 0:
        print("  有効な視線データがないため集計できません。")
    elif not res.has_hide_rate_col:
        print("  ※ CSVに colorbar_hide_rate 列がないため、段階別集計はスキップしました。")
    else:
        print("  hide_rate | フレーム数 |  楽譜 (%) | カラーバー (%) | その他 (%)")
        print("  ----------+------------+-----------+----------------+-----------")
        for item in res.hide_rate_results:
            rate_str = f"{item.colorbar_hide_rate:9.2f}" if item.colorbar_hide_rate is not None else "   (欠損)"
            st = item.stats
            print(
                f"  {rate_str} | {st.frame_count:10d} | {st.score_pct:8.2f}% | "
                f"{st.colorbar_pct:13.2f}% | {st.other_pct:9.2f}%"
            )
        print("  ----------+------------+-----------+----------------+-----------")
        print(
            f"  {'合計(ALL)':<9} | {res.valid_target_frames:10d} | {res.score_pct:8.2f}% | "
            f"{res.colorbar_pct:13.2f}% | {res.other_pct:9.2f}%"
        )

    if show_hist and not valid_frames.empty:
        print("-" * 72)
        print("【4. gaze_norm_x 分布ヒストグラム（範囲調整の参考用）】")
        bins = [i * 0.05 for i in range(21)]
        clipped = valid_frames["gaze_norm_x"].clip(0.0, 1.0)
        counts = pd.cut(clipped, bins=bins, include_lowest=True).value_counts().sort_index()
        max_c = max(int(counts.max()), 1)
        s_min, s_max = res.score_range
        c_min, c_max = res.colorbar_range
        for idx, (interval, cnt) in enumerate(counts.items()):
            left = 0.0 if idx == 0 else float(interval.left)
            right = float(interval.right)
            in_s = max(left, s_min) < min(right, s_max)
            in_c = max(left, c_min) < min(right, c_max)
            if in_s and in_c:
                tag = "*"
            elif in_s:
                tag = "S"  # Score
            elif in_c:
                tag = "C"  # Colorbar
            else:
                tag = " "
            bar = "#" * int(round(cnt / max_c * 30))
            print(f"  [{left:4.2f}, {right:4.2f}] ({tag}) {cnt:5d} | {bar}")

    print("=" * 72)


def expand_csv_paths(patterns: Iterable[str]) -> list[Path]:
    """ワイルドカードやディレクトリを含む入力パスを展開する。"""
    resolved: list[Path] = []
    for pat in patterns:
        matches = sorted(glob.glob(pat))
        if matches:
            for m in matches:
                p = Path(m)
                if p.is_dir():
                    resolved.extend(sorted(p.glob("*.csv")))
                elif p.is_file():
                    resolved.append(p)
        else:
            p = Path(pat)
            if p.is_dir():
                resolved.extend(sorted(p.glob("*.csv")))
            else:
                resolved.append(p)
    # 重複除去（順序維持）
    seen: set[Path] = set()
    unique: list[Path] = []
    for p in resolved:
        rp = p.resolve()
        if rp not in seen:
            seen.add(rp)
            unique.append(p)
    return unique


def parse_range_arg(values: list[float] | None) -> tuple[float, float] | None:
    if values is None:
        return None
    return (float(values[0]), float(values[1]))


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="ピアノ譜面・視線ログCSVの検証と領域別視線割合(%)の集計を行います。"
    )
    parser.add_argument(
        "csv_paths",
        nargs="*",
        default=DEFAULT_CSV_PATHS,
        help="分析対象のCSVファイルパス（複数指定・ワイルドカード可）",
    )
    parser.add_argument(
        "--condition",
        "-c",
        default=DEFAULT_CONDITION,
        help="分析するシステム条件 (COMPARISON / PROPOSED / ALL)。例: --condition PROPOSED",
    )
    parser.add_argument(
        "--song",
        "-s",
        default=DEFAULT_SONG_NAME,
        help="分析する曲名 (song_name)。例: --song \"きらきら星 (Kirakira)\"",
    )
    parser.add_argument(
        "--score-range",
        nargs=2,
        type=float,
        metavar=("X_MIN", "X_MAX"),
        help="楽譜のX座標範囲を手動で上書き指定 (例: --score-range 0.18 0.43)",
    )
    parser.add_argument(
        "--colorbar-range",
        nargs=2,
        type=float,
        metavar=("X_MIN", "X_MAX"),
        help="カラーバーのX座標範囲を手動で上書き指定 (例: --colorbar-range 0.44 0.56)",
    )
    parser.add_argument(
        "--hist",
        action="store_true",
        help="gaze_norm_x のヒストグラム (S=楽譜, C=カラーバー) を表示する",
    )
    parser.add_argument(
        "--list-songs",
        action="store_true",
        help="設定済みの曲名とX座標範囲の一覧を表示して終了する",
    )
    parser.add_argument(
        "--out-csv",
        type=Path,
        default=None,
        help="集計結果をCSVファイルにも保存する場合の出力先パス",
    )
    return parser.parse_args()


def build_hide_rate_csv_rows(result: AnalysisResult) -> list[dict[str, object]]:
    """集計CSV出力用の colorbar_hide_rate 別サマリ行を構築する。"""
    base = {
        "file": result.file_label,
        "condition": result.condition or "ALL",
        "song_name": result.song_name or "ALL",
        "score_x_min": result.score_range[0],
        "score_x_max": result.score_range[1],
        "colorbar_x_min": result.colorbar_range[0],
        "colorbar_x_max": result.colorbar_range[1],
    }

    if result.hide_rate_results:
        rows: list[dict[str, object]] = []
        for item in result.hide_rate_results:
            st = item.stats
            rows.append(
                {
                    **base,
                    "colorbar_hide_rate": (
                        round(item.colorbar_hide_rate, 2)
                        if item.colorbar_hide_rate is not None
                        else ""
                    ),
                    "frame_count": st.frame_count,
                    "score_pct": round(st.score_pct, 2),
                    "colorbar_pct": round(st.colorbar_pct, 2),
                    "other_pct": round(st.other_pct, 2),
                    "score_count": st.score_count,
                    "colorbar_count": st.colorbar_count,
                    "other_count": st.other_count,
                }
            )
        return rows

    return [
        {
            **base,
            "colorbar_hide_rate": "",
            "frame_count": result.valid_target_frames,
            "score_pct": round(result.score_pct, 2),
            "colorbar_pct": round(result.colorbar_pct, 2),
            "other_pct": round(result.other_pct, 2),
            "score_count": result.score_count,
            "colorbar_count": result.colorbar_count,
            "other_count": result.other_in_screen_count + result.other_out_screen_count,
        }
    ]


def main() -> int:
    args = parse_args()

    if args.list_songs:
        print("登録済み曲名とデフォルトX座標範囲:")
        for name, cfg in SONG_X_RANGES.items():
            print(f"  - {name:<30} | score={cfg['score']} | colorbar={cfg['colorbar']}")
        return 0

    condition = None if (args.condition is None or args.condition.upper() == "ALL") else args.condition
    song_name = None if (args.song is None or args.song.upper() == "ALL") else args.song

    score_range, colorbar_range = resolve_song_ranges(
        song_name=song_name,
        score_override=parse_range_arg(args.score_range),
        colorbar_override=parse_range_arg(args.colorbar_range),
    )

    csv_files = expand_csv_paths(args.csv_paths)
    if not csv_files:
        raise FileNotFoundError("指定されたパスにCSVファイルが見つかりませんでした。")

    dfs: list[pd.DataFrame] = []
    stats_list: list[LoadStats] = []
    for p in csv_files:
        df_one, st = load_and_clean_csv(p)
        if not df_one.empty:
            df_one["_source_file"] = str(p)
            dfs.append(df_one)
        stats_list.append(st)

    merged_df = pd.concat(dfs, ignore_index=True) if dfs else pd.DataFrame()
    print_overview_by_condition_and_song(merged_df)

    file_label = str(csv_files[0]) if len(csv_files) == 1 else f"{len(csv_files)} files ({csv_files[0].name} など)"
    result, valid_frames = analyze_dataframe(
        df=merged_df,
        load_stats_list=stats_list,
        file_label=file_label,
        condition=condition,
        song_name=song_name,
        score_range=score_range,
        colorbar_range=colorbar_range,
    )
    print_report(result, valid_frames, show_hist=args.hist)

    if args.out_csv is not None:
        out_rows = build_hide_rate_csv_rows(result)
        pd.DataFrame(out_rows).to_csv(args.out_csv, index=False, encoding="utf-8-sig")
        print(f"集計結果を保存しました: {args.out_csv} ({len(out_rows)}行)")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
