package dify;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Read data from an Excel .xlsx file and generate a simple SVG chart.
 * Usage:
 *   java dify.ExcelChartGenerator <excel.xlsx> <output.svg> [sheetName|sheetIndex]
 *
 * Data contract (first sheet by default):
 *   Column A: category label
 *   Column B: numeric value
 *   Row 1 is treated as header if column B is non-numeric.
 */
public class ExcelChartGenerator {
    public static void main(String[] args) {
        if (args.length < 2) {
            printUsage();
            return;
        }

        Path excelPath = Paths.get(args[0]);
        Path outputPath = Paths.get(args[1]);
        String sheetSelector = args.length >= 3 ? args[2] : null;

        try {
            ChartData data = ExcelChartReader.read(excelPath, sheetSelector);
            String svg = SvgChartRenderer.renderBarChart(data, 800, 450);
            Files.write(outputPath, svg.getBytes(StandardCharsets.UTF_8));
            System.out.println("Chart saved to " + outputPath.toAbsolutePath());
        } catch (Exception e) {
            System.err.println("Failed to generate chart: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("Usage: java dify.ExcelChartGenerator <excel.xlsx> <output.svg> [sheetName|sheetIndex]");
        System.out.println("Example: java dify.ExcelChartGenerator data.xlsx chart.svg Sheet1");
    }

    static class ChartData {
        private final String title;
        private final List<String> categories;
        private final List<Double> values;

        ChartData(String title, List<String> categories, List<Double> values) {
            this.title = title;
            this.categories = categories;
            this.values = values;
        }
    }

    static class ExcelChartReader {
        static ChartData read(Path excelPath, String sheetSelector) throws IOException {
            if (!Files.exists(excelPath)) {
                throw new IOException("Excel file not found: " + excelPath);
            }

            try (ZipFile zipFile = new ZipFile(excelPath.toFile())) {
                List<String> sharedStrings = loadSharedStrings(zipFile);
                List<SheetInfo> sheets = loadWorkbookSheets(zipFile);
                if (sheets.isEmpty()) {
                    sheets = Collections.singletonList(new SheetInfo("Sheet1", "xl/worksheets/sheet1.xml"));
                }

                SheetInfo sheet = selectSheet(sheets, sheetSelector);
                Map<Integer, Map<Integer, String>> cells = loadSheetCells(zipFile, sheet.path, sharedStrings);
                return extractChartData(cells, sheet.name);
            }
        }

        private static SheetInfo selectSheet(List<SheetInfo> sheets, String selector) {
            if (selector == null || selector.trim().isEmpty()) {
                return sheets.get(0);
            }

            String trimmed = selector.trim();
            if (trimmed.matches("\\d+")) {
                int index = Integer.parseInt(trimmed) - 1;
                if (index < 0 || index >= sheets.size()) {
                    throw new IllegalArgumentException("Sheet index out of range: " + trimmed);
                }
                return sheets.get(index);
            }

            for (SheetInfo info : sheets) {
                if (info.name.equalsIgnoreCase(trimmed)) {
                    return info;
                }
            }

            throw new IllegalArgumentException("Sheet not found: " + selector);
        }

        private static ChartData extractChartData(Map<Integer, Map<Integer, String>> cells, String sheetName) {
            if (cells.isEmpty()) {
                throw new IllegalArgumentException("No data found in sheet: " + sheetName);
            }

            int maxRow = 0;
            for (Integer rowIndex : cells.keySet()) {
                maxRow = Math.max(maxRow, rowIndex);
            }

            Map<Integer, String> row0 = cells.get(0);
            String title = "Excel Chart";
            int dataStartRow = 0;
            if (row0 != null) {
                String headerValue = row0.get(1);
                if (headerValue != null && !headerValue.trim().isEmpty() && !isNumeric(headerValue)) {
                    title = headerValue.trim();
                    dataStartRow = 1;
                }
            }

            List<String> categories = new ArrayList<>();
            List<Double> values = new ArrayList<>();

            for (int rowIndex = dataStartRow; rowIndex <= maxRow; rowIndex++) {
                Map<Integer, String> row = cells.get(rowIndex);
                if (row == null) {
                    continue;
                }

                String category = row.get(0);
                String valueText = row.get(1);
                Double value = parseDouble(valueText);
                if (value == null) {
                    continue;
                }

                if (category == null || category.trim().isEmpty()) {
                    category = "Row " + (rowIndex + 1);
                }
                categories.add(category.trim());
                values.add(value);
            }

            if (categories.isEmpty()) {
                throw new IllegalArgumentException("No numeric values found in column B.");
            }

            return new ChartData(title, categories, values);
        }

        private static List<SheetInfo> loadWorkbookSheets(ZipFile zipFile) throws IOException {
            ZipEntry workbookEntry = zipFile.getEntry("xl/workbook.xml");
            ZipEntry relsEntry = zipFile.getEntry("xl/_rels/workbook.xml.rels");

            if (workbookEntry == null || relsEntry == null) {
                return Collections.emptyList();
            }

            Map<String, String> relationshipTargets = new HashMap<>();
            Document relsDoc = readXml(zipFile, relsEntry);
            NodeList relNodes = relsDoc.getElementsByTagName("Relationship");
            for (int i = 0; i < relNodes.getLength(); i++) {
                Element rel = (Element) relNodes.item(i);
                String id = rel.getAttribute("Id");
                String target = rel.getAttribute("Target");
                if (id != null && target != null) {
                    relationshipTargets.put(id, target);
                }
            }

            List<SheetInfo> sheets = new ArrayList<>();
            Document workbookDoc = readXml(zipFile, workbookEntry);
            NodeList sheetNodes = workbookDoc.getElementsByTagName("sheet");
            for (int i = 0; i < sheetNodes.getLength(); i++) {
                Element sheet = (Element) sheetNodes.item(i);
                String name = sheet.getAttribute("name");
                String relId = sheet.getAttribute("r:id");
                String target = relationshipTargets.get(relId);
                if (target == null) {
                    continue;
                }
                String path = target.startsWith("/") ? target.substring(1) : "xl/" + target;
                sheets.add(new SheetInfo(name, path));
            }
            return sheets;
        }

        private static List<String> loadSharedStrings(ZipFile zipFile) throws IOException {
            ZipEntry entry = zipFile.getEntry("xl/sharedStrings.xml");
            if (entry == null) {
                return Collections.emptyList();
            }

            Document doc = readXml(zipFile, entry);
            NodeList stringNodes = doc.getElementsByTagName("si");
            List<String> sharedStrings = new ArrayList<>(stringNodes.getLength());
            for (int i = 0; i < stringNodes.getLength(); i++) {
                Element si = (Element) stringNodes.item(i);
                sharedStrings.add(readSharedStringItem(si));
            }
            return sharedStrings;
        }

        private static String readSharedStringItem(Element si) {
            NodeList textNodes = si.getElementsByTagName("t");
            if (textNodes.getLength() == 0) {
                return "";
            }
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < textNodes.getLength(); i++) {
                builder.append(textNodes.item(i).getTextContent());
            }
            return builder.toString();
        }

        private static Map<Integer, Map<Integer, String>> loadSheetCells(
                ZipFile zipFile,
                String sheetPath,
                List<String> sharedStrings
        ) throws IOException {
            ZipEntry entry = zipFile.getEntry(sheetPath);
            if (entry == null) {
                throw new IOException("Sheet not found: " + sheetPath);
            }

            Document doc = readXml(zipFile, entry);
            NodeList cellNodes = doc.getElementsByTagName("c");
            Map<Integer, Map<Integer, String>> cells = new LinkedHashMap<>();
            for (int i = 0; i < cellNodes.getLength(); i++) {
                Element cell = (Element) cellNodes.item(i);
                String ref = cell.getAttribute("r");
                if (ref == null || ref.isEmpty()) {
                    continue;
                }
                CellRef cellRef = CellRef.parse(ref);
                String value = readCellValue(cell, sharedStrings);
                if (value == null) {
                    continue;
                }
                cells.computeIfAbsent(cellRef.row, key -> new LinkedHashMap<>())
                        .put(cellRef.col, value);
            }
            return cells;
        }

        private static String readCellValue(Element cell, List<String> sharedStrings) {
            String type = cell.getAttribute("t");
            if ("s".equals(type)) {
                String text = getChildText(cell, "v");
                if (text == null) {
                    return null;
                }
                int index = Integer.parseInt(text);
                if (index < 0 || index >= sharedStrings.size()) {
                    return null;
                }
                return sharedStrings.get(index);
            }

            if ("inlineStr".equals(type)) {
                NodeList inlineNodes = cell.getElementsByTagName("is");
                if (inlineNodes.getLength() == 0) {
                    return null;
                }
                Element inline = (Element) inlineNodes.item(0);
                NodeList textNodes = inline.getElementsByTagName("t");
                if (textNodes.getLength() == 0) {
                    return null;
                }
                StringBuilder builder = new StringBuilder();
                for (int i = 0; i < textNodes.getLength(); i++) {
                    builder.append(textNodes.item(i).getTextContent());
                }
                return builder.toString();
            }

            String value = getChildText(cell, "v");
            if (value == null) {
                value = getChildText(cell, "t");
            }
            return value;
        }

        private static String getChildText(Element parent, String tagName) {
            NodeList nodes = parent.getElementsByTagName(tagName);
            if (nodes.getLength() == 0) {
                return null;
            }
            return nodes.item(0).getTextContent();
        }

        private static Document readXml(ZipFile zipFile, ZipEntry entry) throws IOException {
            try (InputStream inputStream = zipFile.getInputStream(entry)) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                disableExternalEntities(factory);
                DocumentBuilder builder = factory.newDocumentBuilder();
                return builder.parse(inputStream);
            } catch (Exception e) {
                throw new IOException("Failed to parse XML: " + entry.getName(), e);
            }
        }

        private static void disableExternalEntities(DocumentBuilderFactory factory) {
            try {
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
            }
            try {
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            } catch (Exception ignored) {
            }
            try {
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            } catch (Exception ignored) {
            }
            try {
                factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            } catch (Exception ignored) {
            }
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
        }

        private static boolean isNumeric(String value) {
            return parseDouble(value) != null;
        }

        private static Double parseDouble(String value) {
            if (value == null) {
                return null;
            }
            String trimmed = value.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Double.parseDouble(trimmed.replace(",", ""));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    static class SvgChartRenderer {
        static String renderBarChart(ChartData data, int width, int height) {
            int marginLeft = 60;
            int marginRight = 20;
            int marginTop = 40;
            int marginBottom = 70;

            int plotWidth = width - marginLeft - marginRight;
            int plotHeight = height - marginTop - marginBottom;
            int originX = marginLeft;
            int originY = height - marginBottom;

            double maxValue = data.values.stream().mapToDouble(v -> v).max().orElse(1);
            double niceMax = niceCeil(maxValue);
            if (niceMax <= 0) {
                niceMax = 1;
            }

            StringBuilder sb = new StringBuilder();
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
                    .append(width).append("\" height=\"").append(height)
                    .append("\" viewBox=\"0 0 ").append(width).append(" ").append(height).append("\">\n");
            sb.append("<rect width=\"100%\" height=\"100%\" fill=\"white\" />\n");

            sb.append("<text x=\"").append(width / 2).append("\" y=\"20\" text-anchor=\"middle\" ")
                    .append("font-family=\"Arial\" font-size=\"16\" fill=\"#222\">")
                    .append(escapeXml(data.title)).append("</text>\n");

            sb.append("<line x1=\"").append(originX).append("\" y1=\"").append(originY)
                    .append("\" x2=\"").append(originX + plotWidth).append("\" y2=\"").append(originY)
                    .append("\" stroke=\"#333\" />\n");
            sb.append("<line x1=\"").append(originX).append("\" y1=\"").append(originY)
                    .append("\" x2=\"").append(originX).append("\" y2=\"").append(originY - plotHeight)
                    .append("\" stroke=\"#333\" />\n");

            sb.append("<text x=\"").append(originX - 8).append("\" y=\"").append(originY + 4)
                    .append("\" text-anchor=\"end\" font-size=\"10\" font-family=\"Arial\">0</text>\n");
            sb.append("<text x=\"").append(originX - 8).append("\" y=\"").append(originY - plotHeight + 4)
                    .append("\" text-anchor=\"end\" font-size=\"10\" font-family=\"Arial\">")
                    .append(formatNumber(niceMax)).append("</text>\n");

            int count = data.values.size();
            double slotWidth = plotWidth / (double) count;
            double barWidth = slotWidth * 0.7;
            double gap = slotWidth - barWidth;

            for (int i = 0; i < count; i++) {
                double value = data.values.get(i);
                double heightRatio = value / niceMax;
                double barHeight = heightRatio * plotHeight;
                double x = originX + i * slotWidth + gap / 2.0;
                double y = originY - barHeight;

                sb.append("<rect x=\"").append(round(x)).append("\" y=\"").append(round(y))
                        .append("\" width=\"").append(round(barWidth)).append("\" height=\"")
                        .append(round(barHeight)).append("\" fill=\"#4F81BD\" />\n");

                double labelX = x + barWidth / 2.0;
                sb.append("<text x=\"").append(round(labelX)).append("\" y=\"")
                        .append(originY + 18).append("\" text-anchor=\"middle\" ")
                        .append("font-size=\"10\" font-family=\"Arial\">")
                        .append(escapeXml(data.categories.get(i))).append("</text>\n");

                sb.append("<text x=\"").append(round(labelX)).append("\" y=\"")
                        .append(round(y - 4)).append("\" text-anchor=\"middle\" ")
                        .append("font-size=\"10\" font-family=\"Arial\" fill=\"#333\">")
                        .append(formatNumber(value)).append("</text>\n");
            }

            sb.append("</svg>\n");
            return sb.toString();
        }

        private static double niceCeil(double value) {
            if (value <= 0) {
                return 1;
            }
            double exponent = Math.floor(Math.log10(value));
            double base = Math.pow(10, exponent);
            double scaled = value / base;
            double nice;
            if (scaled <= 1) {
                nice = 1;
            } else if (scaled <= 2) {
                nice = 2;
            } else if (scaled <= 5) {
                nice = 5;
            } else {
                nice = 10;
            }
            return nice * base;
        }

        private static String formatNumber(double value) {
            if (value == Math.rint(value)) {
                return String.valueOf((long) value);
            }
            return String.format("%.2f", value);
        }

        private static String escapeXml(String text) {
            if (text == null) {
                return "";
            }
            return text.replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace("\"", "&quot;")
                    .replace("'", "&apos;");
        }

        private static String round(double value) {
            return String.format("%.2f", value);
        }
    }

    static class SheetInfo {
        final String name;
        final String path;

        SheetInfo(String name, String path) {
            this.name = name == null ? "" : name;
            this.path = path;
        }
    }

    static class CellRef {
        final int row;
        final int col;

        CellRef(int row, int col) {
            this.row = row;
            this.col = col;
        }

        static CellRef parse(String ref) {
            int col = 0;
            int row = 0;
            int i = 0;
            while (i < ref.length() && Character.isLetter(ref.charAt(i))) {
                char ch = Character.toUpperCase(ref.charAt(i));
                col = col * 26 + (ch - 'A' + 1);
                i++;
            }
            while (i < ref.length() && Character.isDigit(ref.charAt(i))) {
                row = row * 10 + (ref.charAt(i) - '0');
                i++;
            }
            return new CellRef(row - 1, col - 1);
        }
    }
}
