"""D-pad navigation: move focus to a target element without the model counting key presses.

Phone agents tap coordinates. TVs have no touch, so the model picks a target
element and this module drives focus toward it with arrow keys, re-reading the
screen after each press. This makes the agent far more reliable than asking an
LLM to emit "RIGHT x7, DOWN x2".
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Callable

from .ui import Element, Screen


@dataclass
class Target:
    label: str
    bounds: tuple[int, int, int, int]
    resource_id: str

    @classmethod
    def of(cls, el: Element) -> "Target":
        return cls(el.label, el.bounds, el.resource_id)


def _dist(a: tuple[float, float], b: tuple[float, float]) -> float:
    return ((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2) ** 0.5


def relocate(screen: Screen, target: Target) -> Element | None:
    """Find the target again after the screen changed (ids are not stable between dumps)."""
    tc = ((target.bounds[0] + target.bounds[2]) / 2, (target.bounds[1] + target.bounds[3]) / 2)
    candidates = [e for e in screen.elements
                  if (target.label and e.label == target.label)
                  or (target.resource_id and e.resource_id == target.resource_id and not target.label)]
    # Prefer focusable matches: Google TV repeats the focused card's title as a text-only
    # block under the row, and chasing that makes focus oscillate.
    focusable = [e for e in candidates if e.focusable]
    candidates = focusable or candidates
    if not candidates:
        # Fall back to the focusable element closest to where the target used to be.
        candidates = [e for e in screen.elements if e.focusable and e.contains(tc)]
    if not candidates:
        return None
    return min(candidates, key=lambda e: _dist(e.center, tc))


def is_on_target(screen: Screen, target_el: Element) -> bool:
    f = screen.focused
    if f is None:
        return False
    if f.id == target_el.id or f.bounds == target_el.bounds:
        return True
    # Focus is on a container that wraps the target (common for cards), or inside the target.
    if target_el.id in f.parent_ids or f.id in target_el.parent_ids:
        return True
    return f.contains(target_el.center) and target_el.area <= f.area * 1.5


def directions_toward(src: tuple[float, float], dst: tuple[float, float]) -> list[str]:
    """Return candidate directions, best first."""
    dx, dy = dst[0] - src[0], dst[1] - src[1]
    horiz = "RIGHT" if dx > 0 else "LEFT"
    vert = "DOWN" if dy > 0 else "UP"
    # Reach the target's row first: TV UIs are rows of horizontally scrolling carousels
    # under a tab bar, and moving sideways in the wrong row scrolls carousels or, on the
    # tab bar, switches the whole page (seen on Google TV: RIGHT from "Home" opens "Apps").
    if abs(dy) > 40:
        order = [vert, horiz]
    else:
        order = [horiz, vert]
    if abs(dx) < 10:
        order = [vert]
    if abs(dy) < 10:
        order = [horiz]
    return order


def focus_element(
    target_el: Element,
    read_screen: Callable[[], Screen],
    press: Callable[[str], None],
    max_presses: int = 25,
) -> tuple[bool, str]:
    target = Target.of(target_el)
    screen = read_screen()
    if screen.focused is None:
        press("DOWN")  # wake focus on screens that start unfocused
        screen = read_screen()

    presses = 0
    stuck_dirs: set[str] = set()
    visits: dict[tuple, int] = {}
    while presses < max_presses:
        current_target = relocate(screen, target)
        if current_target is None:
            return False, f"Target \"{target.label}\" disappeared from the screen after {presses} presses."
        if is_on_target(screen, current_target):
            return True, f"Focused \"{current_target.label}\" in {presses} presses."
        focused = screen.focused
        if focused is None:
            return False, "Lost focus while navigating."
        state = (focused.bounds, focused.label)
        visits[state] = visits.get(state, 0) + 1
        if visits[state] > 2:
            return False, (f"Focus is going in circles around \"{focused.label}\" without reaching "
                           f"\"{target.label}\". Try a different route.")
        options = [d for d in directions_toward(focused.center, current_target.center) if d not in stuck_dirs]
        if not options:
            return False, (f"Could not reach \"{target.label}\": focus is stuck on \"{focused.label}\". "
                           "Try a different route (e.g. BACK, or navigate to a parent row first).")
        direction = options[0]
        # Compare label too: Google TV carousels keep focus at a fixed slot and scroll the
        # row underneath, so the focused bounds stay the same while the item changes.
        before = (focused.bounds, focused.label)
        press(direction)
        presses += 1
        screen = read_screen()
        after = (screen.focused.bounds, screen.focused.label) if screen.focused else None
        if after == before:
            stuck_dirs.add(direction)
        else:
            stuck_dirs.clear()
    return False, f"Gave up after {max_presses} presses without reaching \"{target.label}\"."
