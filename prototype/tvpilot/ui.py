"""Parse a uiautomator XML dump into a compact list of elements the model can reason over.

On a TV the key concept is *focus*: exactly one element is focused and the
D-pad moves focus between focusable elements. So we keep every focusable or
text-bearing node, mark which one is focused, and give each a short id.
"""
from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field

_BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


@dataclass
class Element:
    id: int
    label: str
    cls: str
    resource_id: str
    bounds: tuple[int, int, int, int]  # left, top, right, bottom
    focusable: bool
    focused: bool
    selected: bool
    checked: bool | None
    scrollable: bool
    parent_ids: list[int] = field(default_factory=list)

    @property
    def center(self) -> tuple[float, float]:
        l, t, r, b = self.bounds
        return ((l + r) / 2, (t + b) / 2)

    @property
    def area(self) -> int:
        l, t, r, b = self.bounds
        return max(0, r - l) * max(0, b - t)

    def contains(self, point: tuple[float, float]) -> bool:
        l, t, r, b = self.bounds
        return l <= point[0] <= r and t <= point[1] <= b

    def short(self) -> str:
        kind = self.cls.rsplit(".", 1)[-1]
        flags = []
        if self.focused:
            flags.append("FOCUSED")
        if self.selected:
            flags.append("selected")
        if self.checked is not None:
            flags.append("on" if self.checked else "off")
        if self.scrollable:
            flags.append("scrollable")
        if not self.focusable:
            flags.append("text-only")
        flag_str = f" [{', '.join(flags)}]" if flags else ""
        return f"#{self.id} {kind} \"{self.label}\" @{list(self.bounds)}{flag_str}"


@dataclass
class Screen:
    app: str
    elements: list[Element]

    @property
    def focused(self) -> Element | None:
        # The innermost focused node is the most precise one.
        focused = [e for e in self.elements if e.focused]
        return min(focused, key=lambda e: e.area) if focused else None

    def get(self, element_id: int) -> Element | None:
        return next((e for e in self.elements if e.id == element_id), None)

    def to_prompt(self, max_elements: int = 120) -> str:
        lines = [f"Foreground app: {self.app}"]
        f = self.focused
        lines.append(f"Currently focused: {f.short() if f else 'nothing (press a D-pad key to wake focus)'}")
        if not any(e.focusable and e.label for e in self.elements):
            # Web-rendered apps (YouTube, Prime Video) expose only unlabeled views.
            lines.append("NOTE: this app exposes no labeled elements. Use the screenshot to see what is "
                         "focused, and navigate with D-pad keys instead of focus/select.")
        lines.append("Elements:")
        for e in self.elements[:max_elements]:
            lines.append("  " + e.short())
        if len(self.elements) > max_elements:
            lines.append(f"  ... {len(self.elements) - max_elements} more not shown")
        return "\n".join(lines)


def _bool(node: ET.Element, attr: str) -> bool:
    return node.get(attr) == "true"


def _own_label(node: ET.Element) -> str:
    return (node.get("text") or node.get("content-desc") or "").strip()


def _descendant_text(node: ET.Element, limit: int = 80) -> str:
    parts: list[str] = []
    for d in node.iter():
        t = _own_label(d)
        if t and t not in parts:
            parts.append(t)
        if sum(len(p) for p in parts) > limit:
            break
    return " | ".join(parts)[:limit]


def parse_ui(xml: str, app: str = "unknown") -> Screen:
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return Screen(app=app, elements=[])

    elements: list[Element] = []

    def walk(node: ET.Element, ancestors: list[int]) -> None:
        my_ancestors = ancestors
        if node.tag == "node":
            m = _BOUNDS.match(node.get("bounds", ""))
            focusable = _bool(node, "focusable") or _bool(node, "clickable")
            own = _own_label(node)
            if m and (focusable or own):
                bounds = tuple(int(x) for x in m.groups())
                if bounds[2] > bounds[0] and bounds[3] > bounds[1]:
                    label = own or (_descendant_text(node) if focusable else "")
                    el = Element(
                        id=len(elements) + 1,
                        label=label.replace("\n", " ")[:80],
                        cls=node.get("class", ""),
                        resource_id=node.get("resource-id", ""),
                        bounds=bounds,  # type: ignore[arg-type]
                        focusable=focusable,
                        focused=_bool(node, "focused"),
                        selected=_bool(node, "selected"),
                        checked=_bool(node, "checked") if _bool(node, "checkable") else None,
                        scrollable=_bool(node, "scrollable"),
                        parent_ids=list(ancestors),
                    )
                    elements.append(el)
                    my_ancestors = ancestors + [el.id]
        for child in node:
            walk(child, my_ancestors)

    walk(root, [])
    return Screen(app=app, elements=elements)
