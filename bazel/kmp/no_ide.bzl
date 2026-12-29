"""Keeps targets out of an IDE sync."""

def no_ide(tags):
    """`tags` with `no-ide`, which a sync skips (`drop_no_ide` in `.bazelproject`).

    A rule's macro wraps its tags in this when the targets are too slow to build in a sync, or compile the app a second
    time in the exec configuration.
    """
    tags = tags or []
    return tags if "no-ide" in tags else tags + ["no-ide"]
