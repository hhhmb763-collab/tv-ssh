package com.tvssh.app;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.List;

/**
 * 真终端模拟器（仿 Termux 的屏幕模型）：字符网格 + 光标 + 滚动区 + 备用屏幕。
 * TUI 程序（CodeBuddy/vim/top/htop/tmux）的重绘序列按真实语义执行，
 * 不再把每一帧追加到文本流里。
 */
class TermGrid {
    static class Cell {
        String ch = " ";
        int fg = -1, bg = -1;
        boolean bold;
        Cell copy() { Cell c = new Cell(); c.ch = ch; c.fg = fg; c.bg = bg; c.bold = bold; return c; }
    }

    private int cols, rows;
    private Cell[][] grid;
    private Cell[][] altGrid;
    private boolean alt;
    private int cx, cy;
    private int savedX, savedY;
    private int scrollTop, scrollBottom;
    private boolean pendingWrap;
    private boolean wrapMode = true;
    private boolean cursorVisible = true;
    private final List<Cell[]> history = new ArrayList<>();
    private static final int HISTORY_MAX = 600;

    // SGR 状态
    private int curFg = -1, curBg = -1;
    private boolean curBold;

    // 解析状态（跨分片）
    private int state; // 0 normal 1 esc 2 csi 3 osc 4 esc-intermediate 5 dcs/apc
    private final StringBuilder csi = new StringBuilder();

    private static final int[] PALETTE = {
            0xFF000000, 0xFFCD0000, 0xFF00CD00, 0xFFCDCD00,
            0xFF0000EE, 0xFFCD00CD, 0xFF00CDCD, 0xFFE5E5E5,
            0xFF7F7F7F, 0xFFFF0000, 0xFF00FF00, 0xFFFFFF00,
            0xFF5C5CFF, 0xFFFF00FF, 0xFF00FFFF, 0xFFFFFFFF};

    TermGrid(int cols, int rows) {
        this.cols = Math.max(10, cols);
        this.rows = Math.max(5, rows);
        grid = blank(this.cols, this.rows);
        scrollBottom = this.rows - 1;
    }

    private Cell[][] blank(int c, int r) {
        Cell[][] g = new Cell[r][c];
        for (int y = 0; y < r; y++)
            for (int x = 0; x < c; x++) g[y][x] = new Cell();
        return g;
    }

    synchronized void resize(int newCols, int newRows) {
        newCols = Math.max(10, newCols);
        newRows = Math.max(5, newRows);
        if (newCols == cols && newRows == rows) return;
        grid = resizeGrid(grid, newCols, newRows);
        if (altGrid != null) altGrid = resizeGrid(altGrid, newCols, newRows);
        cols = newCols;
        rows = newRows;
        cx = Math.min(cx, cols - 1);
        cy = Math.min(cy, rows - 1);
        scrollTop = 0;
        scrollBottom = rows - 1;
        pendingWrap = false;
    }

    private Cell[][] resizeGrid(Cell[][] g, int c, int r) {
        Cell[][] n = blank(c, r);
        for (int y = 0; y < Math.min(r, g.length); y++)
            for (int x = 0; x < Math.min(c, g[y].length); x++)
                n[y][x] = g[y][x];
        return n;
    }

    synchronized void clearAll() {
        grid = blank(cols, rows);
        history.clear();
        cx = 0; cy = 0; pendingWrap = false;
    }

    // ------------------------------------------------------------ 输入解析
    synchronized void feed(String text) {
        int i = 0, len = text.length();
        while (i < len) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            switch (state) {
                case 0: // normal
                    if (cp == 0x1B) state = 1;
                    else if (cp == '\n' || cp == 0x0B || cp == 0x0C) lineFeed();
                    else if (cp == '\r') { cx = 0; pendingWrap = false; }
                    else if (cp == '\b') { cx = Math.max(0, cx - 1); pendingWrap = false; }
                    else if (cp == '\t') {
                        cx = Math.min(cols - 1, (cx / 8 + 1) * 8);
                        pendingWrap = false;
                    } else if (cp == 0x07 || cp == 0x00 || cp == 0x0E || cp == 0x0F) {
                        // bell / NUL / SO / SI 忽略
                    } else if (cp >= 0x20) putChar(cp);
                    break;
                case 1: // ESC
                    if (cp == '[') { state = 2; csi.setLength(0); }
                    else if (cp == ']') state = 3;
                    else if (cp == 'P' || cp == 'X' || cp == '^' || cp == '_') state = 5;
                    else if (cp == '(' || cp == ')' || cp == '*' || cp == '+' || cp == '#') state = 4;
                    else {
                        state = 0;
                        if (cp == '7') { savedX = cx; savedY = cy; }
                        else if (cp == '8') { cx = savedX; cy = savedY; pendingWrap = false; }
                        else if (cp == 'D') lineFeed();
                        else if (cp == 'E') { cx = 0; lineFeed(); }
                        else if (cp == 'M') reverseIndex();
                        else if (cp == 'c') clearAll();
                    }
                    break;
                case 4: // 字符集等中间符，吃掉一个字符
                    state = 0;
                    break;
                case 3: // OSC，到 BEL 或 ST
                    if (cp == 0x07) state = 0;
                    else if (cp == 0x1B) state = 6;
                    break;
                case 5: // DCS/APC/PM/SOS，到 ST
                    if (cp == 0x1B) state = 6;
                    break;
                case 6: // ESC 在字符串内，期望 \
                    state = 0;
                    break;
                case 2: // CSI
                    if (cp >= 0x40 && cp <= 0x7E) {
                        handleCsi((char) cp, csi.toString());
                        state = 0;
                    } else {
                        csi.appendCodePoint(cp);
                        if (csi.length() > 64) state = 0;
                    }
                    break;
            }
        }
    }

    private void putChar(int cp) {
        int w = charWidth(cp);
        if (w == 0) { // 组合字符：拼到前一格
            int px = pendingWrap ? cols - 1 : Math.max(0, cx - 1);
            Cell c = grid[cy][px];
            if (!" ".equals(c.ch)) c.ch += new String(Character.toChars(cp));
            return;
        }
        if (pendingWrap) {
            cx = 0;
            lineFeed();
            pendingWrap = false;
        }
        if (cx + w > cols) { // 宽字符放不下：换行
            cx = 0;
            lineFeed();
        }
        Cell c = grid[cy][cx];
        c.ch = new String(Character.toChars(cp));
        c.fg = curFg; c.bg = curBg; c.bold = curBold;
        if (w == 2 && cx + 1 < cols) {
            Cell n = grid[cy][cx + 1];
            n.ch = "";
            n.fg = curFg; n.bg = curBg; n.bold = curBold;
        }
        cx += w;
        if (cx >= cols) {
            cx = cols - 1;
            if (wrapMode) pendingWrap = true;
        }
    }

    private void lineFeed() {
        pendingWrap = false;
        if (cy == scrollBottom) scrollUp(1);
        else if (cy < rows - 1) cy++;
    }

    private void reverseIndex() {
        pendingWrap = false;
        if (cy == scrollTop) scrollDown(1);
        else if (cy > 0) cy--;
    }

    private void scrollUp(int n) {
        for (int k = 0; k < n; k++) {
            if (!alt && scrollTop == 0) {
                Cell[] line = new Cell[cols];
                for (int x = 0; x < cols; x++) line[x] = grid[0][x].copy();
                history.add(line);
                if (history.size() > HISTORY_MAX) history.remove(0);
            }
            for (int y = scrollTop; y < scrollBottom; y++) grid[y] = grid[y + 1];
            grid[scrollBottom] = blankRow();
        }
    }

    private void scrollDown(int n) {
        for (int k = 0; k < n; k++) {
            for (int y = scrollBottom; y > scrollTop; y--) grid[y] = grid[y - 1];
            grid[scrollTop] = blankRow();
        }
    }

    private Cell[] blankRow() {
        Cell[] r = new Cell[cols];
        for (int x = 0; x < cols; x++) {
            r[x] = new Cell();
            r[x].bg = curBg;
        }
        return r;
    }

    private int param(String[] parts, int idx, int def) {
        if (idx >= parts.length || parts[idx].isEmpty()) return def;
        try { return Integer.parseInt(parts[idx]); } catch (Exception e) { return def; }
    }

    private void handleCsi(char fin, String ps) {
        boolean priv = ps.startsWith("?");
        String body = priv ? ps.substring(1) : ps;
        String[] parts = body.split(";", -1);
        int n = Math.max(1, param(parts, 0, 1));
        pendingWrap = false;
        switch (fin) {
            case 'A': cy = Math.max(0, cy - n); break;
            case 'B': case 'e': cy = Math.min(rows - 1, cy + n); break;
            case 'C': case 'a': cx = Math.min(cols - 1, cx + n); break;
            case 'D': cx = Math.max(0, cx - n); break;
            case 'E': cy = Math.min(rows - 1, cy + n); cx = 0; break;
            case 'F': cy = Math.max(0, cy - n); cx = 0; break;
            case 'G': case '`': cx = clamp(param(parts, 0, 1) - 1, 0, cols - 1); break;
            case 'H': case 'f':
                cy = clamp(param(parts, 0, 1) - 1, 0, rows - 1);
                cx = clamp(param(parts, 1, 1) - 1, 0, cols - 1);
                break;
            case 'd': cy = clamp(param(parts, 0, 1) - 1, 0, rows - 1); break;
            case 'J': {
                int mode = param(parts, 0, 0);
                if (mode == 0) {
                    eraseRange(cy, cx, cols - 1);
                    for (int y = cy + 1; y < rows; y++) grid[y] = blankRow();
                } else if (mode == 1) {
                    for (int y = 0; y < cy; y++) grid[y] = blankRow();
                    eraseRange(cy, 0, cx);
                } else {
                    for (int y = 0; y < rows; y++) grid[y] = blankRow();
                    if (mode == 3) history.clear();
                }
                break;
            }
            case 'K': {
                int mode = param(parts, 0, 0);
                if (mode == 0) eraseRange(cy, cx, cols - 1);
                else if (mode == 1) eraseRange(cy, 0, cx);
                else eraseRange(cy, 0, cols - 1);
                break;
            }
            case 'L': // 插入行
                if (cy >= scrollTop && cy <= scrollBottom) {
                    for (int k = 0; k < n; k++) {
                        for (int y = scrollBottom; y > cy; y--) grid[y] = grid[y - 1];
                        grid[cy] = blankRow();
                    }
                }
                break;
            case 'M': // 删除行
                if (cy >= scrollTop && cy <= scrollBottom) {
                    for (int k = 0; k < n; k++) {
                        for (int y = cy; y < scrollBottom; y++) grid[y] = grid[y + 1];
                        grid[scrollBottom] = blankRow();
                    }
                }
                break;
            case 'P': { // 删除字符
                Cell[] row = grid[cy];
                for (int x = cx; x < cols; x++) {
                    row[x] = x + n < cols ? row[x + n] : new Cell();
                }
                break;
            }
            case '@': { // 插入空白
                Cell[] row = grid[cy];
                for (int x = cols - 1; x >= cx; x--) {
                    row[x] = x - n >= cx ? row[x - n] : new Cell();
                }
                break;
            }
            case 'X': eraseRange(cy, cx, Math.min(cols - 1, cx + n - 1)); break;
            case 'S': scrollUp(n); break;
            case 'T': scrollDown(n); break;
            case 'r': {
                int top = param(parts, 0, 1) - 1;
                int bot = param(parts, 1, rows) - 1;
                if (top >= 0 && bot > top && bot < rows) {
                    scrollTop = top;
                    scrollBottom = bot;
                } else {
                    scrollTop = 0;
                    scrollBottom = rows - 1;
                }
                cx = 0; cy = 0;
                break;
            }
            case 's': savedX = cx; savedY = cy; break;
            case 'u': cx = savedX; cy = savedY; break;
            case 'm': applySgr(parts); break;
            case 'h': case 'l': {
                boolean on = fin == 'h';
                for (String p : parts) {
                    int mode = param(new String[]{p}, 0, 0);
                    if (priv && (mode == 1049 || mode == 1047 || mode == 47)) {
                        if (on && !alt) {
                            altGrid = grid;
                            grid = blank(cols, rows);
                            alt = true;
                            savedX = cx; savedY = cy;
                            cx = 0; cy = 0;
                        } else if (!on && alt) {
                            grid = altGrid != null ? altGrid : blank(cols, rows);
                            altGrid = null;
                            alt = false;
                            cx = savedX; cy = savedY;
                        }
                        scrollTop = 0;
                        scrollBottom = rows - 1;
                    } else if (priv && mode == 25) {
                        cursorVisible = on;
                    } else if (priv && mode == 7) {
                        wrapMode = on;
                    }
                    // 2004 bracketed paste / 1000+ mouse 等忽略
                }
                break;
            }
            default:
                break;
        }
    }

    private void eraseRange(int y, int x0, int x1) {
        for (int x = x0; x <= x1 && x < cols; x++) {
            Cell c = new Cell();
            c.bg = curBg;
            grid[y][x] = c;
        }
    }

    private int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void applySgr(String[] parts) {
        if (parts.length == 1 && parts[0].isEmpty()) {
            curFg = -1; curBg = -1; curBold = false;
            return;
        }
        for (int i = 0; i < parts.length; i++) {
            int code = param(parts, i, 0);
            if (code == 0) { curFg = -1; curBg = -1; curBold = false; }
            else if (code == 1) curBold = true;
            else if (code == 22) curBold = false;
            else if (code >= 30 && code <= 37) curFg = PALETTE[code - 30];
            else if (code == 39) curFg = -1;
            else if (code >= 40 && code <= 47) curBg = PALETTE[code - 40];
            else if (code == 49) curBg = -1;
            else if (code >= 90 && code <= 97) curFg = PALETTE[code - 90 + 8];
            else if (code >= 100 && code <= 107) curBg = PALETTE[code - 100 + 8];
            else if ((code == 38 || code == 48) && i + 1 < parts.length) {
                int mode = param(parts, i + 1, 0);
                int color = -1;
                if (mode == 5 && i + 2 < parts.length) {
                    color = color256(param(parts, i + 2, 0));
                    i += 2;
                } else if (mode == 2 && i + 4 < parts.length) {
                    color = 0xFF000000 | (param(parts, i + 2, 0) << 16)
                            | (param(parts, i + 3, 0) << 8) | param(parts, i + 4, 0);
                    i += 4;
                }
                if (color != -1) {
                    if (code == 38) curFg = color; else curBg = color;
                }
            }
            // 2/3/4/7/9 等属性忽略
        }
    }

    private int color256(int n) {
        if (n < 16) return PALETTE[Math.max(0, n)];
        if (n >= 232) {
            int v = 8 + (n - 232) * 10;
            return 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        n -= 16;
        int[] steps = {0, 95, 135, 175, 215, 255};
        return 0xFF000000 | (steps[n / 36] << 16) | (steps[(n / 6) % 6] << 8) | steps[n % 6];
    }

    private int charWidth(int cp) {
        if (cp == 0) return 0;
        if (cp < 32 || (cp >= 0x7F && cp < 0xA0)) return 0;
        int type = Character.getType(cp);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK) return 0;
        if ((cp >= 0x1100 && cp <= 0x115F) || (cp >= 0x2E80 && cp <= 0xA4CF)
                || (cp >= 0xAC00 && cp <= 0xD7A3) || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0xFE30 && cp <= 0xFE6F) || (cp >= 0xFF00 && cp <= 0xFF60)
                || (cp >= 0xFFE0 && cp <= 0xFFE6) || (cp >= 0x20000 && cp <= 0x3FFFD)
                || (cp >= 0x1F300 && cp <= 0x1FAFF)) return 2;
        return 1;
    }

    // ------------------------------------------------------------ 渲染
    synchronized SpannableStringBuilder render(boolean cursorBlinkOn) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        int from = Math.max(0, history.size() - 120);
        for (int i = from; i < history.size(); i++) {
            appendRow(out, history.get(i), -1, false);
        }
        int lastRow = rows - 1;
        while (lastRow > cy && rowBlank(grid[lastRow])) lastRow--;
        for (int y = 0; y <= lastRow; y++) {
            appendRow(out, grid[y], y == cy ? cx : -1,
                    cursorBlinkOn && cursorVisible);
        }
        return out;
    }

    private boolean rowBlank(Cell[] row) {
        for (Cell c : row) {
            if (!" ".equals(c.ch) && !"".equals(c.ch)) return false;
            if (c.bg != -1) return false;
        }
        return true;
    }

    private void appendRow(SpannableStringBuilder out, Cell[] row,
                           int cursorX, boolean showCursor) {
        int last = row.length - 1;
        while (last >= 0 && " ".equals(row[last].ch) && row[last].bg == -1
                && last != cursorX) last--;
        int runStart = out.length();
        int runFg = Integer.MIN_VALUE, runBg = Integer.MIN_VALUE;
        boolean runBold = false;
        for (int x = 0; x <= last; x++) {
            Cell c = row[x];
            boolean isCursor = x == cursorX && showCursor;
            int fg = isCursor ? 0xFF000000 : c.fg;
            int bg = isCursor ? 0xFFFFFFFF : c.bg;
            if (fg != runFg || bg != runBg || c.bold != runBold) {
                applyRun(out, runStart, runFg, runBg, runBold);
                runStart = out.length();
                runFg = fg; runBg = bg; runBold = c.bold;
            }
            out.append(c.ch.isEmpty() ? "" : c.ch);
            if (isCursor && " ".equals(c.ch)) {
                // 光标格已用白底空格呈现
            }
        }
        applyRun(out, runStart, runFg, runBg, runBold);
        out.append('\n');
    }

    private void applyRun(SpannableStringBuilder out, int start,
                          int fg, int bg, boolean bold) {
        int end = out.length();
        if (end <= start) return;
        if (fg != -1 && fg != Integer.MIN_VALUE) {
            out.setSpan(new ForegroundColorSpan(fg), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (bg != -1 && bg != Integer.MIN_VALUE) {
            out.setSpan(new BackgroundColorSpan(bg), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (bold) {
            out.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    synchronized String plainText() {
        StringBuilder sb = new StringBuilder();
        for (Cell[] line : history) appendPlain(sb, line);
        for (int y = 0; y < rows; y++) appendPlain(sb, grid[y]);
        return sb.toString();
    }

    private void appendPlain(StringBuilder sb, Cell[] row) {
        int last = row.length - 1;
        while (last >= 0 && " ".equals(row[last].ch)) last--;
        for (int x = 0; x <= last; x++) sb.append(row[x].ch);
        sb.append('\n');
    }
}
