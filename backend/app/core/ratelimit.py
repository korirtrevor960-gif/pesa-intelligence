import threading
import time
from collections import deque


class RateLimiter:
    """Sliding-window limiter held in process memory.

    Good for a single-process self-hosted deployment. With several workers each has its own
    window, so put a limit on the reverse proxy as well if you scale out.
    """

    def __init__(self) -> None:
        self._hits: dict[str, deque[float]] = {}
        self._lock = threading.Lock()

    def allow(self, key: str, limit: int, window_seconds: float = 60.0, now: float | None = None) -> bool:
        t = time.monotonic() if now is None else now
        with self._lock:
            q = self._hits.setdefault(key, deque())
            while q and q[0] <= t - window_seconds:
                q.popleft()
            if len(q) >= limit:
                return False
            q.append(t)
            if len(self._hits) > 20_000:
                self._prune(t, window_seconds)
            return True

    def _prune(self, t: float, window: float) -> None:
        for k in [k for k, q in self._hits.items() if not q or q[-1] <= t - window]:
            del self._hits[k]
