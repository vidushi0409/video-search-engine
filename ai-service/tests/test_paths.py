import pytest

from app import config
from app.paths import UnsafePathError, resolve_in_storage, to_storage_relative


@pytest.fixture
def storage(tmp_path, monkeypatch):
    root = tmp_path / "storage"
    (root / "videos" / "12").mkdir(parents=True)
    (root / "videos" / "12" / "original.mov").write_bytes(b"x")
    (tmp_path / "secret.txt").write_text("not for you")
    monkeypatch.setattr(config, "STORAGE_DIR", root)
    return root


def test_relative_path_inside_storage_is_accepted(storage):
    path = resolve_in_storage("videos/12/original.mov")
    assert path == (storage / "videos" / "12" / "original.mov").resolve()


def test_backslashes_and_harmless_dots_are_fine(storage):
    assert resolve_in_storage("videos\\12\\.\\original.mov").name == "original.mov"
    assert resolve_in_storage("videos/12/../12/original.mov").name == "original.mov"


@pytest.mark.parametrize("bad", [
    "../secret.txt",                      # one level up, to a file that really exists
    "videos/../../secret.txt",            # down, then further up
    "videos/12/../../../secret.txt",
    "/etc/passwd",                        # absolute (Linux, Mac)
    "C:/Windows/win.ini",                 # absolute with a drive (Windows)
    "C:\\Windows\\win.ini",
    "\\\\server\\share\\file.mp4",        # network path
    "D:secret.txt",                       # drive without a slash
    "",
    "   ",
])
def test_paths_that_leave_storage_are_refused(storage, bad):
    with pytest.raises(UnsafePathError):
        resolve_in_storage(bad)


def test_to_storage_relative_uses_forward_slashes(storage):
    assert to_storage_relative(storage / "videos" / "12" / "original.mov") == \
        "videos/12/original.mov"
