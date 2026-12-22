"""Turning the relative paths that Java sends into real file paths, safely.

Java and Python share the storage/ folder and pass files by path, for example
"videos/12/original.mov". A path must never lead outside storage/: "../../secret.txt",
"C:/Windows/win.ini" or "/etc/passwd" are refused, even if such a file exists.
"""

from pathlib import Path, PurePosixPath, PureWindowsPath

from app import config


class UnsafePathError(ValueError):
    """The path is absolute or leads outside the storage folder."""


def resolve_in_storage(relative: str) -> Path:
    """Return the real path for `relative` inside STORAGE_DIR, or raise UnsafePathError."""
    if not relative or not relative.strip():
        raise UnsafePathError("Path is empty")
    if (PurePosixPath(relative).is_absolute() or PureWindowsPath(relative).is_absolute()
            or PureWindowsPath(relative).drive):
        raise UnsafePathError(f"Path must be relative to storage/: {relative}")
    storage = Path(config.STORAGE_DIR).resolve()
    # resolve() removes ".." parts and follows links, so we check where it REALLY points.
    full = (storage / relative).resolve()
    if not full.is_relative_to(storage):
        raise UnsafePathError(f"Path leads outside storage/: {relative}")
    return full


def to_storage_relative(path: Path) -> str:
    """The inverse: a path inside STORAGE_DIR as a relative string with forward slashes."""
    return Path(path).resolve().relative_to(Path(config.STORAGE_DIR).resolve()).as_posix()
