package com.campuswall.qa.infrastructure.doc;

import com.campuswall.qa.api.contract.DocParseException;
import com.campuswall.qa.api.contract.IDocTextExtractor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

/**
 * PDF 文本抽取（B3）：调用系统 {@code pdftotext}（poppler-utils），零 Java 第三方依赖。
 *
 * <p>上传内容先写入 {@code logs/tmp} 下的临时文件（文件名由 JDK 生成，与用户上传名无关），
 * 解析结束立即删除；服务器未安装 pdftotext 时抛出可读异常，由管理端提示改为登记 + 手动粘贴。</p>
 */
public final class PdfTextExtractor implements IDocTextExtractor {

    /** pdftotext 超时秒数。 */
    private static final int TIMEOUT_SECONDS = 20;
    /** 临时文件目录。 */
    private static final String TEMP_DIR = "logs/tmp";

    @Override
    public String extension() {
        return "pdf";
    }

    @Override
    public String extract(byte[] content) {
        if (content == null || content.length == 0) {
            throw new DocParseException("pdf 文件内容为空");
        }
        Path input = null;
        try {
            Path workDir = Paths.get(TEMP_DIR);
            Files.createDirectories(workDir);
            input = Files.createTempFile(workDir, "qa-parse-", ".pdf");
            Files.write(input, content);
            return runPdftotext(input);
        } catch (IOException ex) {
            throw new DocParseException("PDF 解析失败：临时文件读写异常（" + ex.getMessage() + "）");
        } finally {
            if (input != null) {
                try {
                    Files.deleteIfExists(input);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响解析结果，留待系统临时目录回收
                }
            }
        }
    }

    /** 调用 pdftotext 输出 UTF-8 文本。 */
    private String runPdftotext(Path input) {
        String executable = System.getProperty("qa.pdf.pdftotext", "pdftotext");
        ProcessBuilder builder = new ProcessBuilder(executable, "-layout", "-enc", "UTF-8", input.toString(), "-");
        builder.redirectErrorStream(false);
        Process process;
        try {
            process = builder.start();
        } catch (IOException ex) {
            throw new DocParseException("服务器未安装 pdftotext（poppler-utils），PDF 暂无法自动解析；"
                    + "可仅登记元数据并手动粘贴正文，或安装后重试");
        }
        try {
            byte[] out = process.getInputStream().readAllBytes();
            byte[] err = process.getErrorStream().readAllBytes();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new DocParseException("PDF 解析超时，请稍后重试或手动粘贴正文");
            }
            if (process.exitValue() != 0) {
                String reason = new String(err, StandardCharsets.UTF_8).trim();
                throw new DocParseException("PDF 解析失败（pdftotext 退出码 " + process.exitValue() + "）："
                        + (reason.isEmpty() ? "文件可能已损坏或已加密" : reason));
            }
            return new String(out, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new DocParseException("PDF 解析失败：读取解析结果异常（" + ex.getMessage() + "）");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new DocParseException("PDF 解析被中断，请重试");
        } finally {
            process.destroy();
        }
    }
}
