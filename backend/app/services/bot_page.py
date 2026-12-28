import json
import re
from html.parser import HTMLParser
from typing import Any

from app.services.notices import plain_text


HEADINGS = {"h1", "h2", "h3", "h4", "h5", "h6", "caption", "summary"}
PARTS = {"p", "div", "li", "blockquote", "aside", "footer", "figcaption", "pre", "table", "details", "ul", "ol"} | HEADINGS
STYLES = {
    "b": "bold", "strong": "bold", "code": "code", "pre": "code",
    "small": "small", "sub": "small", "i": "small", "em": "small", "footer": "small",
}
# 表格左列常用这些符号画树枝，改成原生列表后不再需要。
BRANCH = re.compile(r"^[├└│┌┬─━┃┗┣\s]+")
PAIR = re.compile(r"^([^:：]{1,16})[:：]\s*(?!//)(\S.*)$")
MAX_BUTTONS = 100


def _tidy(text: str) -> str:
    return BRANCH.sub("", " ".join(text.split()))


class _Reader(HTMLParser):
    """把 Telegram 的 HTML 消息拆成标题、段落、表格和代码。"""

    def __init__(self, newline_breaks: bool) -> None:
        super().__init__(convert_charrefs=True)
        self.newline_breaks = newline_breaks
        self.blocks: list[dict[str, Any]] = []
        self.buttons: list[dict[str, Any]] = []
        self.styles: list[str] = []
        self.runs: list[tuple[str, frozenset[str]]] = []
        self.rows: list[list[str]] | None = None
        self.row: list[str] | None = None
        self.cell: list[tuple[str, frozenset[str]]] | None = None
        self.header = False
        self.button: dict[str, Any] | None = None

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        """记录进入的标签。"""

        values = dict(attrs)
        if tag == "br":
            self.handle_data(" ") if self.cell is not None else self.flush()
            return
        if tag in PARTS and self.cell is None:
            self.flush()
        if tag in STYLES or tag in HEADINGS:
            self.styles.append(tag)
        if tag == "table":
            self.rows = []
        elif tag == "tr":
            self.row, self.header = [], True
        elif tag in {"td", "th"}:
            self.cell = []
            self.header = self.header and tag == "th"
        elif tag == "tg-button":
            self.button = {
                "text": "", "callback_data": values.get("data") if values.get("type") == "callback_data" else None,
                "url": values.get("url") if values.get("type") == "url" else None, "style": values.get("style"),
            }

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        """只有换行这类单独的标签需要处理。"""

        if tag == "br":
            self.handle_starttag(tag, attrs)

    def handle_endtag(self, tag: str) -> None:
        """标签结束时收起这一段内容。"""

        if tag in {"td", "th"} and self.cell is not None:
            if self.row is not None:
                self.row.append(_tidy("".join(text for text, _ in self.cell)))
            self.cell = None
        elif tag == "tr" and self.row is not None:
            # 两列表格的表头只是“项目、内容”，不用显示。
            if any(self.row) and not (self.header and len(self.row) == 2) and self.rows is not None:
                self.rows.append(self.row)
            self.row = None
        elif tag == "table" and self.rows is not None:
            if self.rows:
                self.blocks.append({"type": "table", "rows": self.rows})
            self.rows = None
        elif tag == "tg-button" and self.button is not None:
            self.buttons.append(self.button)
            self.button = None
        elif tag in PARTS and self.cell is None:
            self.flush()
        if tag in self.styles:
            del self.styles[len(self.styles) - 1 - self.styles[::-1].index(tag)]

    def handle_data(self, data: str) -> None:
        """收集文字和它的样式。"""

        if self.button is not None:
            self.button["text"] += data
            return
        styles = frozenset(STYLES.get(tag, "bold") for tag in self.styles)
        if self.cell is not None:
            self.cell.append((data, styles))
        elif self.rows is not None and "bold" not in styles:
            return
        elif self.newline_breaks and "pre" not in self.styles:
            for index, line in enumerate(data.split("\n")):
                if index:
                    self.flush()
                self.runs.append((line, styles))
        else:
            self.runs.append((data, styles))

    def flush(self) -> None:
        """把收集到的文字作为一段。"""

        runs, self.runs = [run for run in self.runs if run[0].strip()], self.runs
        whole, self.runs = "".join(text for text, _ in self.runs), []
        if not runs:
            return
        shared = frozenset.intersection(*(styles for _, styles in runs))
        kind = "code" if "code" in shared else "heading" if "bold" in shared else "note" if "small" in shared else "text"
        text = whole.strip() if kind == "code" else _tidy(whole)
        if text:
            self.blocks.append({"type": kind, "text": text})


def _html(content: str, newline_breaks: bool) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    reader = _Reader(newline_breaks)
    reader.feed(content)
    reader.close()
    reader.flush()
    return reader.blocks, reader.buttons


def _markdown(content: str) -> list[dict[str, Any]]:
    blocks: list[dict[str, Any]] = []
    for raw in content.splitlines():
        line = raw.strip()
        if not line or re.fullmatch(r"[|:\-\s]+", line):
            continue
        if line.startswith("|"):
            cells = [_tidy(plain_text(cell, "markdown")) for cell in line.strip("|").split("|")]
            if blocks and blocks[-1]["type"] == "table":
                blocks[-1]["rows"].append(cells)
            else:
                blocks.append({"type": "table", "rows": [cells]})
            continue
        kind = "heading" if re.match(r"#{1,6}\s|(\*\*|__)[^*_]+\1$", line) else "code" if re.fullmatch(r"`[^`]+`", line) else "text"
        text = _tidy(plain_text(re.sub(r"^(#{1,6}|>)\s*", "", line), "markdown"))
        if text:
            blocks.append({"type": kind, "text": text})
    return blocks


def _pairs(blocks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """普通消息没有表格，把连续的“名称：内容”合成一张。"""

    result: list[dict[str, Any]] = []
    for index, block in enumerate(blocks):
        match = PAIR.match(block["text"]) if index and block["type"] == "text" else None
        if not match:
            result.append(block)
        elif result and result[-1]["type"] == "table":
            result[-1]["rows"].append(list(match.groups()))
        else:
            result.append({"type": "table", "rows": [list(match.groups())]})
    return result


def _object(value: Any) -> dict[str, Any]:
    if isinstance(value, str):
        try:
            value = json.loads(value)
        except ValueError:
            return {}
    return value if isinstance(value, dict) else {}


def read_buttons(markup: Any) -> list[list[dict[str, Any]]]:
    """读取消息下方的按钮，只保留 App 能处理的几种。"""

    rows, count = [], 0
    keyboard = _object(markup).get("inline_keyboard")
    for row in keyboard if isinstance(keyboard, list) else []:
        buttons = []
        for item in row if isinstance(row, list) else []:
            if not isinstance(item, dict) or count >= MAX_BUTTONS:
                continue
            copied = item.get("copy_text")
            button = {
                "text": " ".join(str(item.get("text") or "").split())[:80],
                "data": str(item["callback_data"])[:256] if item.get("callback_data") else None,
                "url": str(item["url"]) if re.match(r"https?://", str(item.get("url") or "")) else None,
                "copy": str(copied.get("text") or "") or None if isinstance(copied, dict) else None,
                "danger": item.get("style") == "danger",
            }
            if button["text"] and (button["data"] or button["url"] or button["copy"]):
                buttons.append(button)
                count += 1
        if buttons:
            rows.append(buttons)
    return rows


def read_page(fields: dict[str, Any], rich: bool) -> dict[str, Any]:
    """把一条 Telegram 消息变成 App 能直接排版的页面。"""

    inline: list[dict[str, Any]] = []
    if rich:
        value = fields.get("rich_message")
        message = _object(value) or ({"html": value} if isinstance(value, str) else {})
        if message.get("markdown") and not message.get("html"):
            blocks = _markdown(str(message["markdown"]))
        else:
            blocks, inline = _html(str(next((message[key] for key in ("html", "text", "message") if message.get(key)), "")), False)
    else:
        text, mode = str(fields.get("text") or ""), str(fields.get("parse_mode") or "")
        if mode.lower() == "html":
            blocks, inline = _html(text, True)
        else:
            lines = [_tidy(line) for line in plain_text(text, mode).splitlines()]
            blocks = [{"type": "text", "text": line} for line in lines if line]
        blocks = _pairs(blocks)
    title = blocks.pop(0)["text"] if blocks and "text" in blocks[0] else ""
    buttons = read_buttons(fields.get("reply_markup"))
    if inline:
        buttons = read_buttons({"inline_keyboard": [inline]}) + buttons
    return {"title": title, "blocks": blocks, "buttons": buttons}
