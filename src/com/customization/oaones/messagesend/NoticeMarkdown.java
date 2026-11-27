package com.customization.oaones.messagesend;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class NoticeMarkdown {
    static final int MAX_LENGTH = 64_000;
    private static final int MAX_DEPTH = 80;

    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[ \t]+(.*)|$)");
    private static final Pattern SETEXT = Pattern.compile("^ {0,3}(=+|-+)[ \t]*$");
    private static final Pattern FENCE = Pattern.compile("^( {0,3})(`{3,}|~{3,})(.*)$");
    private static final Pattern QUOTE = Pattern.compile("^ {0,3}>[ \t]?(.*)$");
    private static final Pattern LIST = Pattern.compile("^( {0,3})([-+*]|[0-9]{1,9}[.)])(?:([ \t]+)(.*)|$)");
    private static final Pattern TABLE_DIVIDER = Pattern.compile(":?-+:?");
    private static final Pattern LINK = Pattern.compile(
            "^\\s*(?:<([^<>\\s]*)>|([^\\s<>]+?))(?:[ \t]+(?:\"([^\"]*)\"|'([^']*)'|\\(([^()]*)\\)))?\\s*$");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+");

    private NoticeMarkdown() {}

    static String render(String markdown) {
        if (markdown.length() > MAX_LENGTH) {
            throw NoticeSupport.bad("Markdown 正文过长");
        }
        List<String> lines = new ArrayList<>();
        for (String line : markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            lines.add(expandIndent(line));
        }
        StringBuilder html = new StringBuilder(markdown.length());
        blocks(html, lines, 0, false);
        return NoticeHtml.clean(html.toString(), false);
    }

    private static void blocks(StringBuilder html, List<String> lines, int depth, boolean tight) {
        checkDepth(depth);
        int index = 0;
        while (index < lines.size()) {
            String line = lines.get(index);
            if (line.trim().isEmpty()) {
                index++;
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            Matcher fence = FENCE.matcher(line);
            Matcher list = LIST.matcher(line);
            if (spaces(line) >= 4) {
                index = indentedCode(html, lines, index);
            } else if (isOpeningFence(fence)) {
                index = fencedCode(html, lines, index, fence);
            } else if (heading.matches()) {
                inlineBlock(html, "h" + heading.group(1).length(), headingText(heading.group(2)), depth);
                index++;
            } else if (isRule(line)) {
                html.append("<hr>\n");
                index++;
            } else if (QUOTE.matcher(line).matches()) {
                List<String> quote = new ArrayList<>();
                while (index < lines.size()) {
                    Matcher cursor = QUOTE.matcher(lines.get(index));
                    if (!cursor.matches()) {
                        break;
                    }
                    quote.add(cursor.group(1));
                    index++;
                }
                html.append("<blockquote>\n");
                blocks(html, quote, depth + 1, false);
                html.append("</blockquote>\n");
            } else if (list.matches()) {
                index = list(html, lines, index, list, depth);
            } else if (index + 1 < lines.size() && isTable(line, lines.get(index + 1))) {
                index = table(html, lines, index, depth);
            } else {
                index = paragraph(html, lines, index, depth, tight);
            }
        }
    }

    private static int paragraph(StringBuilder html, List<String> lines, int index, int depth, boolean tight) {
        String first = lines.get(index++);
        StringBuilder text = new StringBuilder(first.substring(spaces(first)));
        while (index < lines.size()) {
            String line = lines.get(index);
            Matcher underline = SETEXT.matcher(line);
            if (underline.matches()) {
                inlineBlock(html, underline.group(1).charAt(0) == '=' ? "h1" : "h2", text.toString(), depth);
                return index + 1;
            }
            if (line.trim().isEmpty() || startsBlock(line)) {
                break;
            }
            text.append('\n').append(line.substring(spaces(line)));
            index++;
        }
        if (tight) {
            inline(html, text.toString(), depth);
            html.append('\n');
        } else {
            inlineBlock(html, "p", text.toString(), depth);
        }
        return index;
    }

    private static boolean startsBlock(String line) {
        return HEADING.matcher(line).matches() || isRule(line) || QUOTE.matcher(line).matches()
                || isOpeningFence(FENCE.matcher(line)) || interruptsParagraph(LIST.matcher(line));
    }

    private static String headingText(String content) {
        String text = content == null ? "" : content.trim();
        int hashes = text.length();
        while (hashes > 0 && text.charAt(hashes - 1) == '#') {
            hashes--;
        }
        return hashes == 0 || text.charAt(hashes - 1) == ' ' || text.charAt(hashes - 1) == '\t'
                ? text.substring(0, hashes).trim() : text;
    }

    private static boolean isRule(String line) {
        int start = spaces(line);
        if (start > 3 || start == line.length()) {
            return false;
        }
        char marker = line.charAt(start);
        if (marker != '*' && marker != '-' && marker != '_') {
            return false;
        }
        int count = 0;
        for (int index = start; index < line.length(); index++) {
            char character = line.charAt(index);
            if (character == marker) {
                count++;
            } else if (character != ' ' && character != '\t') {
                return false;
            }
        }
        return count >= 3;
    }

    private static boolean interruptsParagraph(Matcher list) {
        return list.matches() && list.group(4) != null && !list.group(4).trim().isEmpty()
                && (list.group(2).length() == 1 || list.group(2).startsWith("1") && list.group(2).length() == 2);
    }

    private static boolean isOpeningFence(Matcher fence) {
        return fence.matches() && (fence.group(2).charAt(0) != '`' || fence.group(3).indexOf('`') < 0);
    }

    private static int fencedCode(StringBuilder html, List<String> lines, int index, Matcher fence) {
        int indent = fence.group(1).length();
        String marker = fence.group(2);
        html.append("<pre><code>");
        for (index++; index < lines.size(); index++) {
            String line = lines.get(index);
            int leading = spaces(line);
            int end = runEnd(line, leading, marker.charAt(0));
            if (leading <= 3 && end - leading >= marker.length() && line.substring(end).trim().isEmpty()) {
                index++;
                break;
            }
            if (index < lines.size() - 1 || !line.isEmpty()) {
                escape(html, line.substring(Math.min(leading, indent)));
                html.append('\n');
            }
        }
        html.append("</code></pre>\n");
        return index;
    }

    private static int indentedCode(StringBuilder html, List<String> lines, int index) {
        html.append("<pre><code>");
        int blanks = 0;
        for (; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.trim().isEmpty()) {
                blanks++;
            } else if (spaces(line) >= 4) {
                for (; blanks > 0; blanks--) {
                    html.append('\n');
                }
                escape(html, line.substring(4));
                html.append('\n');
            } else {
                break;
            }
        }
        html.append("</code></pre>\n");
        return index;
    }

    private static int list(StringBuilder html, List<String> lines, int index, Matcher first, int depth) {
        String marker = first.group(2);
        boolean ordered = marker.length() > 1;
        String tag = ordered ? "ol" : "ul";
        char delimiter = marker.charAt(marker.length() - 1);
        int start = ordered ? Integer.parseInt(marker.substring(0, marker.length() - 1)) : 1;
        List<List<String>> items = new ArrayList<>();
        boolean loose = false;
        while (index < lines.size()) {
            Matcher item = LIST.matcher(lines.get(index));
            if (!sameList(item, ordered, delimiter) || isRule(lines.get(index))) {
                break;
            }

            String body = item.group(4) == null ? "" : item.group(4);
            int padding = item.group(3) == null ? 1 : item.group(3).length();
            int indent = item.end(2) + padding;
            if (padding > 4) {
                indent = item.end(2) + 1;
                body = lines.get(index).substring(indent);
            }
            List<String> content = new ArrayList<>();
            content.add(body);
            items.add(content);
            index++;
            int blanks = 0;
            while (index < lines.size()) {
                String continuation = lines.get(index);
                if (continuation.trim().isEmpty()) {
                    blanks++;
                } else if (spaces(continuation) >= indent) {
                    while (blanks > 0) {
                        content.add("");
                        blanks--;
                        loose = true;
                    }
                    content.add(continuation.substring(indent));
                } else {
                    break;
                }
                index++;
            }
            if (blanks > 0 && index < lines.size()) {
                Matcher next = LIST.matcher(lines.get(index));
                loose |= sameList(next, ordered, delimiter) && !isRule(lines.get(index));
            }
        }
        html.append('<').append(tag);
        if (start != 1) {
            html.append(" start=\"").append(start).append('"');
        }
        html.append(">\n");
        for (List<String> content : items) {
            html.append("<li>");
            blocks(html, content, depth + 1, !loose);
            html.append("</li>\n");
        }
        html.append("</").append(tag).append(">\n");
        return index;
    }

    private static boolean sameList(Matcher item, boolean ordered, char delimiter) {
        return item.matches() && (item.group(2).length() > 1) == ordered
                && item.group(2).charAt(item.group(2).length() - 1) == delimiter;
    }

    private static boolean isTable(String header, String divider) {
        if (header.indexOf('|') < 0 || spaces(divider) >= 4) {
            return false;
        }
        List<String> columns = cells(divider);
        if (columns.size() != cells(header).size()) {
            return false;
        }
        for (String column : columns) {
            if (!TABLE_DIVIDER.matcher(column).matches()) {
                return false;
            }
        }
        return !columns.isEmpty();
    }

    private static int table(StringBuilder html, List<String> lines, int index, int depth) {
        List<String> header = cells(lines.get(index));
        html.append("<table><thead>");
        row(html, "th", header, header.size(), depth);
        html.append("</thead>");
        boolean hasBody = false;
        for (index += 2; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.trim().isEmpty() || spaces(line) >= 4 || startsBlock(line)) {
                break;
            }
            if (!hasBody) {
                html.append("<tbody>");
                hasBody = true;
            }
            row(html, "td", cells(line), header.size(), depth);
        }
        if (hasBody) {
            html.append("</tbody>");
        }
        html.append("</table>\n");
        return index;
    }

    private static List<String> cells(String line) {
        String text = line.trim();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        for (int index = text.startsWith("|") ? 1 : 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '|') {
                cells.add(cell.toString().trim());
                cell.setLength(0);
            } else {
                cell.append(character);
                if (character == '\\' && index + 1 < text.length()) {
                    cell.append(text.charAt(++index));
                }
            }
        }
        if (cell.length() > 0 || !text.endsWith("|")) {
            cells.add(cell.toString().trim());
        }
        return cells;
    }

    private static void row(StringBuilder html, String tag, List<String> cells, int width, int depth) {
        html.append("<tr>");
        int present = Math.min(cells.size(), width);
        for (int column = 0; column < present; column++) {
            inlineBlock(html, tag, cells.get(column), depth);
        }
        // 连续空列合并，避免稀疏表格展开成与正文大小不相称的 HTML。
        int missing = width - present;
        if (missing == 1) {
            html.append("<td></td>");
        } else if (missing > 1) {
            html.append("<td colspan=\"").append(missing).append("\"></td>");
        }
        html.append("</tr>");
    }

    private static void inlineBlock(StringBuilder html, String tag, String text, int depth) {
        html.append('<').append(tag).append('>');
        inline(html, text, depth);
        html.append("</").append(tag).append(">\n");
    }

    private static void inline(StringBuilder html, String text, int depth) {
        if (!text.isEmpty()) {
            new Inline(text).render(html, 0, text.length(), depth, true);
        }
    }

    private static final class Inline {
        private final String text;
        // 配对位置提前计算，避免长正文中大量未闭合的标记触发反复扫描。
        private final int[] codeEnds;
        private final int[] bracketEnds;
        private final int[] emphasisEnds;
        private final int[] widerEmphasisEnds;

        private Inline(String text) {
            this.text = text;
            int length = text.length();
            codeEnds = new int[length];
            bracketEnds = new int[length];
            emphasisEnds = new int[length];
            widerEmphasisEnds = new int[length];
            indexCode();
            indexMarkup();
        }

        private void indexCode() {
            Map<Integer, Integer> previous = new HashMap<>();
            for (int index = 0; index < text.length();) {
                char character = text.charAt(index);
                if (character == '\\' && index + 1 < text.length() && punctuation(text.charAt(index + 1))) {
                    index += 2;
                } else if (character == '`') {
                    int end = runEnd(text, index, character);
                    Integer opening = previous.put(end - index, index);
                    if (opening != null) {
                        codeEnds[opening] = index;
                    }
                    index = end;
                } else {
                    index++;
                }
            }
        }

        private void indexMarkup() {
            Deque<Integer> brackets = new ArrayDeque<>();
            Deque<Integer> parentheses = new ArrayDeque<>();
            int angle = -1;
            List<Integer> delimiters = new ArrayList<>();
            for (int index = 0; index < text.length();) {
                char character = text.charAt(index);
                if (character == '\\' && index + 1 < text.length() && punctuation(text.charAt(index + 1))) {
                    index += 2;
                } else if (character == '`') {
                    index = runEnd(text, codeEnds[index] == 0 ? index : codeEnds[index], character);
                } else if (character == '*' || character == '_') {
                    delimiters.add(index);
                    index = runEnd(text, index, character);
                } else {
                    switch (character) {
                        case '[': brackets.push(index); break;
                        case ']': close(brackets, index); break;
                        case '(': parentheses.push(index); break;
                        case ')': close(parentheses, index); break;
                        case '<': angle = index; break;
                        case '>':
                            if (angle >= 0) {
                                bracketEnds[angle] = index;
                                angle = -1;
                            }
                            break;
                        default: break;
                    }
                    index++;
                }
            }
            int[][] next = new int[2][4];
            for (int offset = delimiters.size() - 1; offset >= 0; offset--) {
                int start = delimiters.get(offset);
                char marker = text.charAt(start);
                int end = runEnd(text, start, marker);
                int count = end - start;
                if (count <= 3) {
                    int[] candidates = next[marker == '*' ? 0 : 1];
                    char before = start == 0 ? ' ' : text.charAt(start - 1);
                    char after = end == text.length() ? ' ' : text.charAt(end);
                    boolean beforeSpace = Character.isWhitespace(before);
                    boolean afterSpace = Character.isWhitespace(after);
                    boolean beforePunctuation = punctuation(before);
                    boolean afterPunctuation = punctuation(after);
                    boolean opens = !afterSpace && (!afterPunctuation || beforeSpace || beforePunctuation);
                    boolean closes = !beforeSpace && (!beforePunctuation || afterSpace || afterPunctuation);
                    if (opens && (marker == '*' || !closes || beforePunctuation)) {
                        emphasisEnds[start] = candidates[count];
                        for (int wider = count + 1; wider <= 3; wider++) {
                            int candidate = candidates[wider];
                            int current = widerEmphasisEnds[start];
                            if (candidate != 0 && (current == 0 || candidate < current)) {
                                widerEmphasisEnds[start] = candidate;
                            }
                        }
                    }
                    if (closes && (marker == '*' || !opens || afterPunctuation)) {
                        candidates[count] = start;
                    }
                }
            }
        }

        private void close(Deque<Integer> openings, int index) {
            if (!openings.isEmpty()) {
                bracketEnds[openings.pop()] = index;
            }
        }

        private void render(StringBuilder html, int start, int end, int depth, boolean allowLinks) {
            checkDepth(depth);
            for (int index = start; index < end;) {
                char character = text.charAt(index);
                if (character == '\\' && index + 1 < end && text.charAt(index + 1) == '\n') {
                    html.append("<br>\n");
                    index += 2;
                } else if (character == '\\' && index + 1 < end && punctuation(text.charAt(index + 1))) {
                    escape(html, text.charAt(index + 1));
                    index += 2;
                } else if (character == ' ') {
                    int next = Math.min(end, runEnd(text, index, ' '));
                    if (next + 1 < end && next - index >= 2 && text.charAt(next) == '\n') {
                        html.append("<br>\n");
                        next++;
                    } else if (next < end && text.charAt(next) != '\n') {
                        html.append(text, index, next);
                    }
                    index = next;
                } else if (character == '`') {
                    int next = Math.min(end, runEnd(text, index, character));
                    int close = codeEnds[index];
                    if (close >= next && close + next - index <= end) {
                        String code = text.substring(next, close).replace('\n', ' ');
                        if (code.startsWith(" ") && code.endsWith(" ") && !code.trim().isEmpty()) {
                            code = code.substring(1, code.length() - 1);
                        }
                        html.append("<code>");
                        escape(html, code);
                        html.append("</code>");
                        index = close + next - index;
                    } else {
                        html.append(text, index, next);
                        index = next;
                    }
                } else if (character == '*' || character == '_') {
                    index = emphasis(html, index, end, depth, allowLinks);
                } else if (allowLinks && (character == '[' || character == '!' && index + 1 < end
                        && text.charAt(index + 1) == '[')) {
                    index = link(html, index, end, depth);
                } else if (allowLinks && character == '<' && bracketEnds[index] > index && bracketEnds[index] < end
                        && autolink(html, text.substring(index + 1, bracketEnds[index]))) {
                    index = bracketEnds[index] + 1;
                } else if (character == '&') {
                    int next = entityEnd(text, index, end);
                    if (next > index) {
                        escape(html, decodeEntity(text.substring(index + 1, next)));
                        index = next + 1;
                    } else {
                        escape(html, character);
                        index++;
                    }
                } else {
                    escape(html, character);
                    index++;
                }
            }
        }

        private int emphasis(StringBuilder html, int index, int end, int depth, boolean allowLinks) {
            char marker = text.charAt(index);
            int next = Math.min(end, runEnd(text, index, marker));
            int count = next - index;
            int close = emphasisEnds[index];
            if (close < next || close + count > end) {
                int wider = widerEmphasisEnds[index];
                close = wider == 0 ? 0 : Math.min(end, runEnd(text, wider, marker)) - count;
            }
            if (close <= next || close + count > end) {
                html.append(text, index, next);
                return next;
            }
            String openTag = count == 1 ? "<em>" : count == 2 ? "<strong>" : "<em><strong>";
            String closeTag = count == 1 ? "</em>" : count == 2 ? "</strong>" : "</strong></em>";
            html.append(openTag);
            render(html, next, close, depth + 1, allowLinks);
            html.append(closeTag);
            return close + count;
        }

        private int link(StringBuilder html, int index, int end, int depth) {
            boolean image = text.charAt(index) == '!';
            int opening = image ? index + 1 : index;
            int labelEnd = bracketEnds[opening];
            int destinationStart = labelEnd + 1;
            if (labelEnd > opening && destinationStart < end && text.charAt(destinationStart) == '(') {
                int destinationEnd = bracketEnds[destinationStart];
                if (destinationEnd > destinationStart && destinationEnd < end) {
                    String destination = text.substring(destinationStart + 1, destinationEnd);
                    Matcher link = LINK.matcher(destination);
                    if (destination.trim().isEmpty() || link.matches()) {
                        String url = destination.trim().isEmpty() ? "" : decode(link.group(1) == null ? link.group(2) : link.group(1));
                        String title = destination.trim().isEmpty() ? null
                                : link.group(3) != null ? link.group(3) : link.group(4) != null ? link.group(4) : link.group(5);
                        if (image) {
                            if (NoticeHtml.allowedImage(url)) {
                                html.append("<img src=\"");
                                escape(html, url);
                                html.append("\" alt=\"");
                                escape(html, decode(text.substring(opening + 1, labelEnd)));
                                html.append('"');
                                appendTitle(html, title == null ? null : decode(title));
                                html.append('>');
                            }
                        } else {
                            openLink(html, url, title == null ? null : decode(title));
                            render(html, opening + 1, labelEnd, depth + 1, false);
                            html.append("</a>");
                        }
                        return destinationEnd + 1;
                    }
                }
            }
            escape(html, text.charAt(index));
            return index + 1;
        }
    }

    private static boolean autolink(StringBuilder html, String target) {
        String url = target;
        if (!NoticeHtml.allowedLink(url) && EMAIL.matcher(target).matches()) {
            url = "mailto:" + target;
        }
        if (!NoticeHtml.allowedLink(url)) {
            return false;
        }
        openLink(html, url, null);
        escape(html, target);
        html.append("</a>");
        return true;
    }

    private static void openLink(StringBuilder html, String url, String title) {
        html.append("<a");
        if (NoticeHtml.allowedLink(url)) {
            html.append(" href=\"");
            escape(html, url);
            html.append('"');
        }
        appendTitle(html, title);
        html.append('>');
    }

    private static void appendTitle(StringBuilder html, String title) {
        if (title != null) {
            html.append(" title=\"");
            escape(html, title);
            html.append('"');
        }
    }

    private static String decode(String text) {
        StringBuilder decoded = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\\' && index + 1 < text.length() && punctuation(text.charAt(index + 1))) {
                decoded.append(text.charAt(++index));
            } else if (character == '&') {
                int end = entityEnd(text, index, text.length());
                if (end > index) {
                    decoded.append(decodeEntity(text.substring(index + 1, end)));
                    index = end;
                } else {
                    decoded.append(character);
                }
            } else {
                decoded.append(character);
            }
        }
        return decoded.toString();
    }

    private static int entityEnd(String text, int start, int end) {
        int index = start + 1;
        int limit = Math.min(end, index + 32);
        while (index < limit) {
            char character = text.charAt(index);
            if (character == ';') {
                return index;
            }
            if (!Character.isLetterOrDigit(character) && character != '#') {
                break;
            }
            index++;
        }
        return -1;
    }

    private static String decodeEntity(String entity) {
        if (entity.startsWith("#")) {
            try {
                boolean hex = entity.startsWith("#x") || entity.startsWith("#X");
                int codePoint = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
                if (Character.isValidCodePoint(codePoint) && codePoint != 0
                        && (codePoint < Character.MIN_SURROGATE || codePoint > Character.MAX_SURROGATE)) {
                    return new String(Character.toChars(codePoint));
                }
                return "\ufffd";
            } catch (NumberFormatException invalid) {
                return "&" + entity + ";";
            }
        }
        return NoticeHtml.namedEntity(entity);
    }

    private static void escape(StringBuilder html, String text) {
        for (int index = 0; index < text.length(); index++) {
            escape(html, text.charAt(index));
        }
    }

    private static void escape(StringBuilder html, char character) {
        switch (character) {
            case '&': html.append("&amp;"); break;
            case '<': html.append("&lt;"); break;
            case '>': html.append("&gt;"); break;
            case '"': html.append("&quot;"); break;
            case 0: html.append('\ufffd'); break;
            default: html.append(character); break;
        }
    }

    private static int runEnd(String text, int start, char character) {
        int index = start;
        while (index < text.length() && text.charAt(index) == character) {
            index++;
        }
        return index;
    }

    private static int spaces(String text) {
        return runEnd(text, 0, ' ');
    }

    private static String expandIndent(String text) {
        int indent = 0;
        int index = 0;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == ' ') {
                indent++;
            } else if (character == '\t') {
                indent += 4 - indent % 4;
            } else {
                break;
            }
            index++;
        }
        if (indent == index) {
            return text;
        }
        char[] padding = new char[indent];
        Arrays.fill(padding, ' ');
        return new String(padding) + text.substring(index);
    }

    private static boolean punctuation(char character) {
        return character >= '!' && character <= '/' || character >= ':' && character <= '@'
                || character >= '[' && character <= '`' || character >= '{' && character <= '~';
    }

    private static void checkDepth(int depth) {
        if (depth > MAX_DEPTH) {
            throw NoticeSupport.bad("Markdown 嵌套层级过深");
        }
    }
}
