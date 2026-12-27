"""Measure elapsed time and transmit cadence without accessing any hardware."""

import argparse
import asyncio
import json
from pathlib import Path
from time import perf_counter

from lumawindows.engine import Device, Engine
from lumawindows.protocol import Target
from lumawindows.score import Cue, Score


async def measure(seconds):
    count = seconds * 10
    duration = count * 100
    ended = asyncio.Event()
    started = final = None
    times = []

    def event(name, value):
        nonlocal started, final
        if name == "playing" and value:
            started = perf_counter()
        elif name == "playing" and not value and started is not None and final is None:
            final = perf_counter()
            ended.set()

    engine = Engine(event)
    await engine.connect(Device("simulation", "transmitter", "测量"))
    original_send = engine.channel.board_frame

    async def send(data):
        times.append(perf_counter())
        return await original_send(data)

    engine.channel.board_frame = send
    score = Score("测量灯谱", tuple(Cue(i * 100, 100, ((0, i % 256, i // 256, 255),))
                                 for i in range(count)))
    try:
        await engine.play(score, 0, 1, 0, False, True, Target(2, 0x1234), 100)
        await asyncio.wait_for(ended.wait(), seconds + 15)
    finally:
        await engine.disconnect()
    intervals = [(b - a) * 1000 for a, b in zip(times, times[1:])]
    return {"backend": "模拟发射板", "score_duration_ms": duration,
            "elapsed_ms": (final - started) * 1000, "end_offset_ms": (final - started) * 1000 - duration,
            "scheduled_frames": count, "sent_frames": len(times), "min_send_interval_ms": min(intervals),
            "max_send_interval_ms": max(intervals)}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("out", type=Path)
    parser.add_argument("--seconds", type=int, default=180, choices=range(5, 1801), metavar="5–1800")
    args = parser.parse_args()
    result = asyncio.run(measure(args.seconds))
    serialized = json.dumps(result, ensure_ascii=False, indent=2)
    args.out.write_text(serialized, encoding="utf-8")
    print(serialized)
    assert result["min_send_interval_ms"] >= 109.9
