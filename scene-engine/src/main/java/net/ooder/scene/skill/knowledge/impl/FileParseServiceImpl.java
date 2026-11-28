package net.ooder.scene.skill.knowledge.impl;

import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.FileParseService;
import net.ooder.scene.skill.knowledge.FileParseException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.text.TextContentRenderer;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 文件解析服务实现
 *
 * <p>支持多种文件格式的解析，包括 PDF、Word、Excel、Markdown、HTML 和纯文本。</p>
 *
 * <h3>支持的文件格式：</h3>
 * <ul>
 *   <li>PDF - application/pdf</li>
 *   <li>Word - application/msword, application/vnd.openxmlformats-officedocument.wordprocessingml.document</li>
 *   <li>Excel - application/vnd.ms-excel, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet</li>
 *   <li>Markdown - com/markdown</li>
 *   <li>HTML - text/html</li>
 *   <li>纯文本 - text/plain</li>
 * </ul>
 *
 * @author ooder
 * @since 4.1.0
 */
@Service
public class FileParseServiceImpl implements FileParseService {

    private static final Logger log = LoggerFactory.getLogger(FileParseServiceImpl.class);

    private static final Map<String, String> EXTENSION_MIME_MAP = new HashMap<>();
    private static final Set<String> SUPPORTED_EXTENSIONS = new HashSet<>();
    private static final Set<String> SUPPORTED_MIME_TYPES = new HashSet<>();

    static {
        EXTENSION_MIME_MAP.put("pdf", "application/pdf");
        EXTENSION_MIME_MAP.put("doc", "application/msword");
        EXTENSION_MIME_MAP.put("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        EXTENSION_MIME_MAP.put("xls", "application/vnd.ms-excel");
        EXTENSION_MIME_MAP.put("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        EXTENSION_MIME_MAP.put("md", "text/markdown");
        EXTENSION_MIME_MAP.put("markdown", "text/markdown");
        EXTENSION_MIME_MAP.put("html", "text/html");
        EXTENSION_MIME_MAP.put("htm", "text/html");
        EXTENSION_MIME_MAP.put("txt", "text/plain");
        EXTENSION_MIME_MAP.put("csv", "text/csv");
        EXTENSION_MIME_MAP.put("json", "application/json");
        EXTENSION_MIME_MAP.put("xml", "application/xml");

        SUPPORTED_EXTENSIONS.addAll(EXTENSION_MIME_MAP.keySet());

        SUPPORTED_MIME_TYPES.add("application/pdf");
        SUPPORTED_MIME_TYPES.add("application/msword");
        SUPPORTED_MIME_TYPES.add("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        SUPPORTED_MIME_TYPES.add("application/vnd.ms-excel");
        SUPPORTED_MIME_TYPES.add("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        SUPPORTED_MIME_TYPES.add("text/markdown");
        SUPPORTED_MIME_TYPES.add("text/html");
        SUPPORTED_MIME_TYPES.add("text/plain");
        SUPPORTED_MIME_TYPES.add("text/csv");
        SUPPORTED_MIME_TYPES.add("application/json");
        SUPPORTED_MIME_TYPES.add("application/xml");
    }

    @Override
    public Document parse(InputStream input, String fileName) throws FileParseException {
        if (input == null) {
            throw new FileParseException(fileName, "Input stream cannot be null");
        }

        String extension = getExtension(fileName);
        String mimeType = getMimeType(fileName);

        log.info("Parsing file: {}, extension: {}, mimeType: {}", fileName, extension, mimeType);

        try {
            String content = parseContent(input, fileName, extension, mimeType);

            Document document = new Document();
            document.setDocId(generateDocId(fileName));
            document.setTitle(extractTitle(fileName, content));
            document.setContent(content);
            document.setType(extension != null ? extension.toLowerCase() : "unknown");
            document.setMimeType(mimeType);
            document.setSource(Document.SOURCE_UPLOAD);
            document.setFilePath(fileName);
            document.setCreatedAt(System.currentTimeMillis());
            document.setUpdatedAt(System.currentTimeMillis());
            document.setStatus(Document.STATUS_PROCESSING);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("originalFileName", fileName);
            metadata.put("parsedAt", System.currentTimeMillis());
            metadata.put("parserVersion", "4.1.0");
            document.setMetadata(metadata);

            log.info("File parsed successfully: {}, content length: {}", fileName, content.length());
            return document;

        } catch (FileParseException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to parse file: {}", fileName, e);
            throw new FileParseException(fileName, mimeType, "Failed to parse file: " + e.getMessage(), e);
        }
    }

    @Override
    public Document parse(InputStream input, String fileName, String mimeType) throws FileParseException {
        if (input == null) {
            throw new FileParseException(fileName, "Input stream cannot be null");
        }

        log.info("Parsing file: {}, mimeType: {}", fileName, mimeType);

        try {
            String extension = getExtensionFromMimeType(mimeType);
            String content = parseContent(input, fileName, extension, mimeType);

            Document document = new Document();
            document.setDocId(generateDocId(fileName));
            document.setTitle(extractTitle(fileName, content));
            document.setContent(content);
            document.setType(extension != null ? extension.toLowerCase() : "unknown");
            document.setMimeType(mimeType);
            document.setSource(Document.SOURCE_UPLOAD);
            document.setFilePath(fileName);
            document.setCreatedAt(System.currentTimeMillis());
            document.setUpdatedAt(System.currentTimeMillis());
            document.setStatus(Document.STATUS_PROCESSING);

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("originalFileName", fileName);
            metadata.put("parsedAt", System.currentTimeMillis());
            metadata.put("parserVersion", "4.1.0");
            document.setMetadata(metadata);

            return document;

        } catch (FileParseException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to parse file: {}", fileName, e);
            throw new FileParseException(fileName, mimeType, "Failed to parse file: " + e.getMessage(), e);
        }
    }

    @Override
    public String parseToText(InputStream input, String fileName) throws FileParseException {
        Document doc = parse(input, fileName);
        return doc.getContent();
    }

    @Override
    public boolean supports(String fileName) {
        if (fileName == null) {
            return false;
        }
        String extension = getExtension(fileName);
        return extension != null && SUPPORTED_EXTENSIONS.contains(extension.toLowerCase());
    }

    @Override
    public boolean supportsMimeType(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        return SUPPORTED_MIME_TYPES.contains(mimeType.toLowerCase());
    }

    @Override
    public Set<String> getSupportedExtensions() {
        return Collections.unmodifiableSet(SUPPORTED_EXTENSIONS);
    }

    @Override
    public Set<String> getSupportedMimeTypes() {
        return Collections.unmodifiableSet(SUPPORTED_MIME_TYPES);
    }

    // ========== 私有方法 ==========

    private String parseContent(InputStream input, String fileName, String extension, String mimeType) 
            throws Exception {
        
        if (extension == null) {
            extension = getExtensionFromMimeType(mimeType);
        }

        if (extension == null) {
            return parseAsPlainText(input);
        }

        switch (extension.toLowerCase()) {
            case "pdf":
                return parsePdf(input);
            case "doc":
            case "docx":
                return parseWord(input);
            case "xls":
            case "xlsx":
                return parseExcel(input);
            case "md":
            case "markdown":
                return parseMarkdown(input);
            case "html":
            case "htm":
                return parseHtml(input);
            case "txt":
            case "csv":
            case "json":
            case "xml":
                return parseAsPlainText(input);
            default:
                log.warn("Unknown file extension: {}, trying plain text", extension);
                return parseAsPlainText(input);
        }
    }

    /**
     * 解析 PDF 文件
     */
    private String parsePdf(InputStream input) throws Exception {
        // ★ 2026-10-03（A1）：PDFBox 统一到 2.0.31（与 Tika 2.9.2 对齐）⇒ Loader.loadPDF 改为 PDDocument.load
        try (PDDocument document = PDDocument.load(input.readAllBytes())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(document);
            return text.trim();
        }
    }

    /**
     * 解析 Word 文件
     * ★ 同时提取段落(Paragraph)和表格(Table)内容，避免表格类docx解析为空
     * ★ 增强: 提取表格列宽/行高/合并单元格信息，保留原始样式结构
     */
    private String parseWord(InputStream input) throws Exception {
        StringBuilder content = new StringBuilder();

        try (XWPFDocument document = new XWPFDocument(input)) {
            // 1. 提取正文段落
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                String text = paragraph.getText();
                if (text != null && !text.trim().isEmpty()) {
                    content.append(text.trim()).append("\n");
                }
            }

            // 2. ★ 提取表格内容（按行/单元格输出，保留表格结构语义+样式信息）
            for (XWPFTable table : document.getTables()) {
                int rowCount = table.getNumberOfRows();
                int colCount = table.getRow(0) != null ? table.getRow(0).getTableCells().size() : 0;
                content.append("\n[表格开始 rows=").append(rowCount).append(" cols=").append(colCount).append("]\n");

                // ★ 提取列宽信息（从单元格宽度获取，单位twips→像素）
                try {
                    if (table.getRow(0) != null) {
                        StringBuilder colWidths = new StringBuilder("[列宽(像素)]");
                        List<XWPFTableCell> firstRowCells = table.getRow(0).getTableCells();
                        boolean hasWidth = false;
                        for (int c = 0; c < firstRowCells.size(); c++) {
                            XWPFTableCell cell = firstRowCells.get(c);
                            long twips = cell.getWidth();
                            if (twips > 0) {
                                int pixels = (int) (twips / 15); // twips → 像素 (1像素≈15twips)
                                colWidths.append(" col").append(c + 1).append("=").append(pixels);
                                hasWidth = true;
                            }
                        }
                        if (hasWidth) {
                            content.append(colWidths).append("\n");
                        }
                    }
                } catch (Exception e) {
                    // 列宽提取失败不影响表格内容解析
                    log.debug("[FileParse] 列宽提取失败(非致命): {}", e.getMessage());
                }

                // 提取每行内容和行高
                for (int r = 0; r < rowCount; r++) {
                    XWPFTableRow row = table.getRow(r);
                    // ★ 提取行高（单位twips→像素）
                    String heightInfo = "";
                    try {
                        if (row.getHeight() > 0) {
                            int heightPixels = (int) (row.getHeight() / 15);
                            heightInfo = " height=" + heightPixels + "px";
                        }
                    } catch (Exception ignored) {}

                    StringBuilder rowContent = new StringBuilder();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        String cellText = cell.getText();
                        if (cellText != null) {
                            cellText = cellText.trim().replaceAll("\\s+", " ");
                            if (!cellText.isEmpty()) {
                                // ★ 检测合并单元格（gridSpan > 1 表示跨列合并）
                                String mergeInfo = "";
                                try {
                                    org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTcPr tcPr = cell.getCTTc().getTcPr();
                                    if (tcPr != null && tcPr.getGridSpan() != null) {
                                        int colspan = tcPr.getGridSpan().getVal().intValue();
                                        if (colspan > 1) {
                                            mergeInfo = "(跨" + colspan + "列)";
                                        }
                                    }
                                } catch (Exception ignored) {}
                                rowContent.append(cellText).append(mergeInfo).append(" | ");
                            }
                        }
                    }
                    if (rowContent.length() > 0) {
                        String rowStr = rowContent.toString();
                        if (rowStr.endsWith(" | ")) {
                            rowStr = rowStr.substring(0, rowStr.length() - 3);
                        }
                        content.append("[行").append(r + 1).append(heightInfo).append("] ").append(rowStr).append("\n");
                    }
                }
                content.append("[表格结束]\n");
            }
        }

        return content.toString().trim();
    }

    /**
     * 解析 Excel 文件
     * ★ 修复: 使用BufferedInputStream+mark/reset判断格式，避免流首字节被消费后无法重新读取
     * ★ 增强: 输出为JSON数组格式(供前端Handsontable消费) + 纯文本格式(供知识库检索)
     */
    private String parseExcel(InputStream input) throws Exception {
        StringBuilder content = new StringBuilder();
        
        // ★ 修复: 使用BufferedInputStream的mark/reset机制判断XLS vs XLSX
        java.io.BufferedInputStream bis = (input instanceof java.io.BufferedInputStream) 
            ? (java.io.BufferedInputStream) input 
            : new java.io.BufferedInputStream(input);
        bis.mark(8);
        byte[] header = new byte[4];
        int read = bis.read(header);
        bis.reset(); // ★ 回退流，确保Workbook能正确读取
        
        boolean isXlsx = (read >= 4 && header[0] == 0x50 && header[1] == 0x4B); // ZIP/XLSX magic: PK
        
        try (Workbook workbook = isXlsx ? new XSSFWorkbook(bis) : new HSSFWorkbook(bis)) {
            
            DataFormatter formatter = new DataFormatter();
            
            // ★ 增强: 同时构建JSON结构化数据(供前端Handsontable)和纯文本(供知识库检索)
            List<Map<String, Object>> sheetsData = new ArrayList<>();
            
            for (int sheetIndex = 0; sheetIndex < workbook.getNumberOfSheets(); sheetIndex++) {
                Sheet sheet = workbook.getSheetAt(sheetIndex);
                content.append("=== Sheet: ").append(sheet.getSheetName()).append(" ===\n");
                
                List<List<String>> sheetRows = new ArrayList<>();
                String[] headers = null;
                int dataRowStart = -1;
                
                for (Row row : sheet) {
                    StringBuilder rowContent = new StringBuilder();
                    List<String> rowData = new ArrayList<>();
                    
                    // ★ 修复(2026-08-29): 必须按列索引遍历(0..lastCellNum)，空单元格补""
                    //   原实现用 for(Cell cell : row) 迭代器会跳过空单元格，导致含空单元格的
                    //   行数据前移错位（如 收款金额列空时，对方户名被推入付款金额列）。
                    int lastCell = row.getLastCellNum();
                    if (lastCell <= 0) {
                        sheetRows.add(rowData);
                        continue;
                    }
                    for (int c = 0; c < lastCell; c++) {
                        Cell cell = row.getCell(c);
                        String cellValue;
                        if (cell == null) {
                            cellValue = "";
                        } else if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA) {
                            // ★ 2026-08-31: 公式单元格保留公式文本（加"="前缀），
                            //   供前端"分析当前数据(公式解释)"检测与 LLM 公式解释（formatCellValue 会返回计算值丢失公式）
                            try {
                                cellValue = "=" + cell.getCellFormula();
                            } catch (Exception fe) {
                                cellValue = formatter.formatCellValue(cell);
                            }
                        } else {
                            cellValue = formatter.formatCellValue(cell);
                        }
                        String val = (cellValue != null && !cellValue.trim().isEmpty()) ? cellValue.trim() : "";
                        rowData.add(val);
                        if (!val.isEmpty()) {
                            rowContent.append(val).append("\t");
                        }
                    }
                    sheetRows.add(rowData);
                    
                    if (rowContent.length() > 0) {
                        content.append(rowContent.toString().trim()).append("\n");
                    }
                    
                    // ★ 自动检测表头行：第一个非空行作为header
                    if (headers == null && rowContent.length() > 0) {
                        headers = rowData.toArray(new String[0]);
                        dataRowStart = row.getRowNum() + 1;
                    }
                }
                
                // ★ 构建Sheet的JSON数据（对象数组格式，供前端消费）
                Map<String, Object> sheetMap = new HashMap<>();
                sheetMap.put("sheetName", sheet.getSheetName());
                sheetMap.put("rowCount", sheetRows.size());
                
                if (headers != null && sheetRows.size() > 1) {
                    // 对象数组格式 [{col1: val1, col2: val2}, ...]
                    List<Map<String, String>> records = new ArrayList<>();
                    for (int r = dataRowStart; r < sheetRows.size(); r++) {
                        List<String> rowVals = sheetRows.get(r);
                        if (rowVals.stream().allMatch(String::isEmpty)) continue; // 跳过空行
                        Map<String, String> record = new LinkedHashMap<>();
                        for (int c = 0; c < headers.length; c++) {
                            String key = headers[c].isEmpty() ? ("col" + (c + 1)) : headers[c];
                            String val = (c < rowVals.size()) ? rowVals.get(c) : "";
                            record.put(key, val);
                        }
                        records.add(record);
                    }
                    sheetMap.put("headers", java.util.Arrays.asList(headers));
                    sheetMap.put("data", records);
                    sheetMap.put("dataFormat", "objectArray");
                } else if (!sheetRows.isEmpty()) {
                    // 二维数组格式 [[val1, val2], ...]
                    sheetMap.put("data", sheetRows);
                    sheetMap.put("dataFormat", "array2d");
                }
                
                sheetsData.add(sheetMap);
                content.append("\n");
            }
            
            // ★ 返回结构化JSON（供前端直接消费）
            // 格式: {"sheets": [{sheetName, headers, data, dataFormat}], "textContent": "纯文本"}
            Map<String, Object> result = new HashMap<>();
            result.put("sheets", sheetsData);
            result.put("textContent", content.toString().trim());
            result.put("format", "xlsx-structured");
            
            return com.alibaba.fastjson2.JSON.toJSONString(result);
        }
    }

    /**
     * 解析 Markdown 文件
     */
    private String parseMarkdown(InputStream input) throws Exception {
        String markdown = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        
        Parser parser = Parser.builder().build();
        Node document = parser.parse(markdown);
        
        TextContentRenderer renderer = TextContentRenderer.builder().build();
        return renderer.render(document).trim();
    }

    /**
     * 解析 HTML 文件
     */
    private String parseHtml(InputStream input) throws Exception {
        String html = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        
        org.jsoup.nodes.Document doc = Jsoup.parse(html);
        
        doc.select("script").remove();
        doc.select("style").remove();
        doc.select("nav").remove();
        doc.select("footer").remove();
        
        String text = doc.text();
        return text.trim();
    }

    /**
     * 解析纯文本文件
     */
    private String parseAsPlainText(InputStream input) throws Exception {
        return new String(input.readAllBytes(), StandardCharsets.UTF_8).trim();
    }

    /**
     * 获取文件扩展名
     */
    private String getExtension(String fileName) {
        if (fileName == null) {
            return null;
        }
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0 && lastDot < fileName.length() - 1) {
            return fileName.substring(lastDot + 1).toLowerCase();
        }
        return null;
    }

    /**
     * 根据 MIME 类型获取扩展名
     */
    private String getExtensionFromMimeType(String mimeType) {
        if (mimeType == null) {
            return null;
        }
        
        switch (mimeType.toLowerCase()) {
            case "application/pdf":
                return "pdf";
            case "application/msword":
                return "doc";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document":
                return "docx";
            case "application/vnd.ms-excel":
                return "xls";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":
                return "xlsx";
            case "text/markdown":
                return "md";
            case "text/html":
                return "html";
            case "text/plain":
                return "txt";
            case "text/csv":
                return "csv";
            case "application/json":
                return "json";
            case "application/xml":
                return "xml";
            default:
                return null;
        }
    }

    /**
     * 获取 MIME 类型
     */
    private String getMimeType(String fileName) {
        String extension = getExtension(fileName);
        if (extension != null) {
            return EXTENSION_MIME_MAP.getOrDefault(extension.toLowerCase(), "application/octet-stream");
        }
        return "application/octet-stream";
    }

    /**
     * 生成文档 ID
     */
    private String generateDocId(String fileName) {
        return "doc-" + System.currentTimeMillis() + "-" + 
               Integer.toHexString(fileName != null ? fileName.hashCode() : new Random().nextInt());
    }

    /**
     * 提取文档标题
     */
    private String extractTitle(String fileName, String content) {
        if (fileName != null) {
            int lastSlash = fileName.lastIndexOf('/');
            int lastBackslash = fileName.lastIndexOf('\\');
            int lastIndex = Math.max(lastSlash, lastBackslash);
            
            String name = lastIndex >= 0 ? fileName.substring(lastIndex + 1) : fileName;
            
            int lastDot = name.lastIndexOf('.');
            if (lastDot > 0) {
                name = name.substring(0, lastDot);
            }
            
            return name;
        }
        
        if (content != null && content.length() > 0) {
            int firstNewline = content.indexOf('\n');
            if (firstNewline > 0 && firstNewline < 100) {
                return content.substring(0, firstNewline).trim();
            }
            if (content.length() > 50) {
                return content.substring(0, 50).trim() + "...";
            }
            return content.trim();
        }
        
        return "Untitled Document";
    }
}
