from scripts.benchmark import MODELS, peak_memory_mb, report


def test_peak_memory_is_a_sensible_number():
    mb = peak_memory_mb()
    assert 10 < mb < 64_000          # a Python process with numpy uses tens of MB at least


def fake_result(model, sec_per_frame, top1_right):
    return {
        "model": model, "device": "cpu", "dim": 768, "load_sec": 20.0, "peak_memory_mb": 2000,
        "sec_per_frame": sec_per_frame, "text_query_ms": 50, "frames_kept": 37,
        "frames_sampled": 150, "pipeline_sec_per_video_min": 8.0,
        "worst_case_sec_per_video_min": 30.0,
        "quality": [{"query": "a red circle", "top1_right": top1_right,
                     "best_right": 0.17, "best_wrong": 0.07}],
    }


def test_report_puts_both_models_side_by_side(tmp_path):
    results = [fake_result(MODELS["B/16"], 0.45, True), fake_result(MODELS["B/32"], 0.15, False)]
    text = "\n".join(report(results, tmp_path / "sample.mp4"))
    assert "B/16" in text and "B/32" in text
    assert "0.450 s per frame" in text and "0.150 s per frame" in text
    assert "1 of 1 queries" in text and "0 of 1 queries" in text
    assert "a red circle" in text
