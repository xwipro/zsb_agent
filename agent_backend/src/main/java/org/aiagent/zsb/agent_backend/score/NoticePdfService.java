package org.aiagent.zsb.agent_backend.score;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.aiagent.zsb.agent_backend.score.ScoreRankDtos.ScoreRankDto;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 把考试院那条一分一档公告整理成「能直接给前端看的图 + 一份可导出的 PDF」。
 *
 * <p>考试院两种发布习惯都兼容：公告里直接挂 PDF 附件就原样存；只贴了一堆分段表截图
 * （四川 2026/2025 都是这种），就把截图逐张落到 {@code upload/score-rank/SC-2026/p01.jpg}
 * 按原顺序存好——前端要的就是这些图，不需要再用 pdf.js 重画一遍。
 *
 * <p>公告里的分段表是按类别分节贴的（理工农医类 / 非理工农医类 / 英语类 / 艺体类 /
 * 退役大学生士兵），图片本身不带类别字样，所以这里顺着公告的 {@code <p>} 小标题切段，
 * 清单里存成 {@code sections}，PDF 里也一段插一页类别页——不留这一层，
 * 32 页连成一片根本分不清哪张是文科哪张是理科。
 *
 * <p>同一批图顺手拼成 {@code upload/score-rank/SC-2026.pdf}，只给「导出 PDF」用。
 *
 * <p>顺序、尺寸都写进 {@code SC-2026.json}（页数、每张图的宽高、PDF 地址），下次请求直接读这份清单，
 * 不再抓站、不再压图。文件都落在 {@code upload/score-rank/} 下，由 {@code /upload/**} 静态供给，
 * 前端拿到的就是同源地址，不需要 token。
 *
 * <p>想重新抓就删掉 {@code upload/score-rank/SC-2026.pdf} 和 {@code .json}。抓取一律顺序 + 间隔，不并发轰对方站点。
 */
@Service
public class NoticePdfService {

    private static final Logger log = LoggerFactory.getLogger(NoticePdfService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 最多取多少张图，防止公告页异常时把整站图片拉一遍 */
    private static final int MAX_IMAGES = 60;
    private static final long MAX_IMAGE_BYTES = 12L * 1024 * 1024;
    /** 截图统一压到这个宽度以内，够看清分数段又不会把文件做到几十兆 */
    private static final int MAX_WIDTH = 1200;
    /** 单页最高 3200pt（约 4 张 A4 高度），再长就收窄，避免做出细长条 */
    private static final float MAX_PAGE_HEIGHT = 3200;
    /** 给前端看的图，JPEG 质量 */
    private static final float IMAGE_QUALITY = 0.82f;
    /** 小于这个宽度的图按站点图标/装饰图跳过 */
    private static final int MIN_WIDTH = 600;
    /** 相邻两次下载之间歇一下，别把考试院站点打崩 */
    private static final long POLITE_GAP_MS = 120;
    /**
     * 缓存版本：分区结构或 PDF 排版一改就 +1，老清单对不上号会自动重建，
     * 免得用户还在看上一版（比如类别整页那种）的 PDF。
     */
    private static final int CACHE_VERSION = 3;
    /** PDF 里正文占页面宽度的比例：和阅读器「中等展示」对齐，铺满会显得字大得像海报 */
    private static final float CONTENT_RATIO = 0.72f;

    private static final Pattern IMG_SRC =
            Pattern.compile("(?i)<img[^>]*?src\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern PDF_HREF =
            Pattern.compile("(?i)href\\s*=\\s*[\"']([^\"']+\\.pdf[^\"']*)[\"']");

    private final ScoreRankService ranks;
    private final Path dir;
    private final HttpClient http;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public NoticePdfService(ScoreRankService ranks,
                            @Value("${app.upload-dir:./upload}") String uploadDir) {
        this.ranks = ranks;
        this.dir = Paths.get(uploadDir).toAbsolutePath().normalize().resolve("score-rank");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** 公告里的一张分段表截图：同源地址 + 原始宽高（前端按比例先占好位置，不跳版） */
    public record ImageDto(String url, int w, int h) {}

    /**
     * 一个类别段落：官网是按「理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵」
     * 分开贴表的，这里原样保留，前端按段落分开显示，不再把 32 张图混成一锅。
     *
     * @param label 短标签，前端做切换用（理工农医类、非理工农医类、英语类、艺体类、退役大学生士兵）
     * @param title 公告里的原话，阅读器里当小标题
     * @param batch 这一段适用的招生类型：普通/建档立卡共用同一张表，退役士兵单独一张
     */
    public record SectionDto(String label, String title, String batch, List<ImageDto> images) {}

    /** 生成结果：url 是 PDF（导出用），sections 是正文截图（展示用），都空表示这次没取到 */
    public record PdfInfo(String province, Integer year, String title, String noticeUrl,
                          String url, int pages, long bytes, List<SectionDto> sections, String note) {}

    /** 清单文件，落在 upload/score-rank/SC-2026.json；v 是缓存结构/排版版本，对不上就重建 */
    private record Manifest(Integer year, String title, String noticeUrl, String pdf,
                            int pages, long bytes, List<SectionDto> sections, Integer v) {}

    /** 解析中间态：公告里一段的标题 + 这段下面按顺序的图片地址 */
    private record SectionSrc(String title, List<String> srcs) {}

    /** 已经生成过的 PDF 地址（只查文件，不触发抓取），没生成过返回 null */
    public String builtUrl(String province, Integer year) {
        if (province == null || year == null) return null;
        String key = ranks.codeOf(province);
        Path file = dir.resolve(key + "-" + year + ".pdf");
        return Files.exists(file) ? "/upload/score-rank/" + file.getFileName() : null;
    }

    /** 确保该省该年有一批可看的图和一份 PDF，没有就现抓现做（已生成直接复用，不提供外部强制重抓口子） */
    public Optional<PdfInfo> ensure(String province, Integer year) {
        Optional<ScoreRankDto> found = ranks.query(province, null, year);
        if (found.isEmpty()) return Optional.empty();
        ScoreRankDto d = found.get();
        String key = ranks.codeOf(d.province()) + "-" + d.year();
        Path pdf = dir.resolve(key + ".pdf");
        Path manifestFile = dir.resolve(key + ".json");

        ReentrantLock lock = locks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            if (Files.exists(pdf) && Files.exists(manifestFile)) {
                Manifest m = readManifest(manifestFile, d);
                if (m != null && hasImages(m.sections())) {
                    return Optional.of(info(d, m));
                }
            }
            Manifest built = build(d, key, pdf);
            log.info("一分一档已整理：{}.pdf（{} 页 / {} KB，{}）", key,
                    built.pages(), Files.size(pdf) / 1024, describe(built.sections()));
            return Optional.of(info(d, built));
        } catch (Exception ex) {
            log.warn("一分一档整理失败 {} {}：{}", d.province(), d.year(), ex.toString());
            return Optional.of(new PdfInfo(d.province(), d.year(), d.title(), d.url(), null, 0, 0, List.of(),
                    "官方公告里的分段表这次没取下来（" + ex.getMessage() + "），可以直接打开官方公告页查看。"));
        } finally {
            lock.unlock();
        }
    }

    /**
     * 删掉某个「省-年」的缓存（PDF + 清单 + 截图目录）。
     *
     * <p>只在确认没有任何会话再引用时调（会话删掉后由历史接口判断），
     * 免得聊天记录没了、硬盘上还留着一堆没人看的图把磁盘堆满。
     */
    public void purge(String key) {
        ReentrantLock lock = locks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            deleteTree(dir.resolve(key));
            Files.deleteIfExists(dir.resolve(key + ".pdf"));
            Files.deleteIfExists(dir.resolve(key + ".json"));
            // 一份都不剩就把外层目录也带走，别留个空的 score-rank 让人看着像没清
            if (isEmpty(dir)) deleteTree(dir);
            log.info("一分一档缓存已清理：{}", key);
        } catch (IOException ex) {
            log.warn("一分一档缓存清理失败 {}：{}", key, ex.toString());
        } finally {
            lock.unlock();
        }
    }

    private static boolean isEmpty(Path root) throws IOException {
        if (!Files.isDirectory(root)) return false;
        try (Stream<Path> list = Files.list(root)) {
            return list.findAny().isEmpty();
        }
    }

    /** 段落里没图的不算数（页脚、装饰图那些都被宽度过滤掉了） */    private static boolean hasImages(List<SectionDto> sections) {
        if (sections == null) return false;
        for (SectionDto s : sections) if (s.images() != null && !s.images().isEmpty()) return true;
        return false;
    }

    private static String describe(List<SectionDto> sections) {
        StringBuilder sb = new StringBuilder();
        for (SectionDto s : sections) {
            if (sb.length() > 0) sb.append("；");
            sb.append(s.label()).append(' ').append(s.images().size()).append(" 张");
        }
        return sb.toString();
    }

    private PdfInfo info(ScoreRankDto d, Manifest m) {
        String note = "这份分段表来自" + d.authority() + "的官方公告，内容与原文一致，可导出 PDF 保存。";
        return new PdfInfo(d.province(), d.year(), d.title(), d.url(), m.pdf(), m.pages(), m.bytes(),
                m.sections() == null ? List.of() : m.sections(), note);
    }

    private Manifest readManifest(Path file, ScoreRankDto d) {
        try {
            Manifest m = JSON.readValue(file.toFile(), Manifest.class);
            if (m == null || !hasImages(m.sections())) return null;
            // 结构或排版改过版本号，老清单直接作废重建，不让用户继续看旧样式
            if (m.v() == null || m.v() != CACHE_VERSION) return null;
            return m;
        } catch (Exception ex) {
            return null;
        }
    }

    private Manifest build(ScoreRankDto d, String key, Path pdf) throws Exception {
        if (d.url() == null || d.url().isBlank()) throw new IOException("这条公告没有官方地址");
        Files.createDirectories(dir);

        // 每次重建都先清掉上一版的截图，避免新旧混在一起
        Path shots = dir.resolve(key);
        deleteTree(shots);
        Files.createDirectories(shots);

        String html = fetchText(d.url());
        List<String> pdfs = links(html, d.url(), PDF_HREF);
        Path tmp = dir.resolve(key + ".pdf.part");
        List<SectionDto> sections = new ArrayList<>();
        int pages;

        if (!pdfs.isEmpty()) {
            // 官方直接给了 PDF 附件：原样存，展示就交给前端指向这份 PDF
            Files.write(tmp, fetchBytes(pdfs.get(0), d.url()));
            Files.move(tmp, pdf, StandardCopyOption.REPLACE_EXISTING);
            pages = pageCount(pdf);
        } else {
            List<SectionSrc> parsed = parseSections(html, d.url());
            if (parsed.isEmpty()) throw new IOException("公告页里既没有 PDF 附件也没有图片");

            try (PDDocument doc = new PDDocument()) {
                int added = 0;
                for (SectionSrc sec : parsed) {
                    if (added >= MAX_IMAGES) break;
                    List<ImageDto> secImages = new ArrayList<>();
                    // 每段第一张表上面压一条窄标题带（类别 + 招生类型），不单开整页，跟官网排版一致
                    boolean needBand = !sec.title().isBlank();
                    for (String src : sec.srcs()) {
                        if (added >= MAX_IMAGES) break;
                        BufferedImage img;
                        try {
                            img = ImageIO.read(new ByteArrayInputStream(fetchBytes(src, d.url())));
                        } catch (Exception ex) {
                            continue; // 单张图挂了不影响整份文件
                        }
                        if (img == null || img.getWidth() < MIN_WIDTH) continue;

                        BufferedImage page = shrink(img);
                        String shotName = String.format("p%02d.jpg", added + 1);
                        Path shot = shots.resolve(shotName);
                        writeJpeg(page, shot);
                        secImages.add(new ImageDto("/upload/score-rank/" + key + "/" + shotName,
                                page.getWidth(), page.getHeight()));

                        addPage(doc, needBand ? withBand(page, sec.title()) : page);
                        needBand = false;
                        added++;
                        Thread.sleep(POLITE_GAP_MS);
                    }
                    if (!secImages.isEmpty()) {
                        String label = labelOf(sec.title());
                        sections.add(new SectionDto(label, sec.title(), batchOf(label), secImages));
                    }
                }
                if (added == 0) throw new IOException("公告里的图片一张都没解析成功");
                doc.getDocumentInformation().setTitle(d.title());
                doc.getDocumentInformation().setAuthor(d.authority());
                doc.save(tmp.toFile());
            }
            pages = pageCount(tmp);
            Files.move(tmp, pdf, StandardCopyOption.REPLACE_EXISTING);
        }

        Manifest m = new Manifest(d.year(), d.title(), d.url(),
                "/upload/score-rank/" + key + ".pdf", pages, Files.size(pdf), sections, CACHE_VERSION);
        JSON.writeValue(dir.resolve(key + ".json").toFile(), m);
        return m;
    }

    private int pageCount(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return doc.getNumberOfPages();
        }
    }

    /**
     * 一张图一页，页宽固定成 A4、页高按图的比例走。
     *
     * <p>图不铺满整页：A4 宽 595pt 里只占 {@link #CONTENT_RATIO}（约 72%），左右留白居中，
     * 这样导出后一段表和阅读器里「中等展示」的观感一致——铺满是「字大得像海报」的主要原因。
     * 页高跟着图的比例走（分段表是窄而长的，硬塞 A4 高度会把数字缩糊），
     * 极长的图再收一点宽度，免得做出怪比例。
     */
    private void addPage(PDDocument doc, BufferedImage img) throws IOException {
        float pageW = PDRectangle.A4.getWidth();
        float margin = 28;
        float usableW = (pageW - margin * 2) * CONTENT_RATIO;
        float scale = usableW / img.getWidth();
        float h = img.getHeight() * scale;
        float w = usableW;
        if (h > MAX_PAGE_HEIGHT) {
            scale = MAX_PAGE_HEIGHT / img.getHeight();
            h = MAX_PAGE_HEIGHT;
            w = img.getWidth() * scale;
        }

        PDPage page = new PDPage(new PDRectangle(pageW, h + margin * 2));
        doc.addPage(page);
        PDImageXObject xobj = JPEGFactory.createFromImage(doc, img, 0.7f);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.drawImage(xobj, (pageW - w) / 2, margin, w, h);
        }
    }

    /** 超宽截图先降到 MAX_WIDTH，并统一成 8 位灰度 + 白底（分段表就是黑白字，灰度又小又清楚） */
    private BufferedImage shrink(BufferedImage src) {
        int w = Math.min(src.getWidth(), MAX_WIDTH);
        int h = Math.max(1, Math.round(src.getHeight() * (w / (float) src.getWidth())));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private void writeJpeg(BufferedImage img, Path file) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(IMAGE_QUALITY);
            }
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    private void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException ignored) {
                    /* 删不掉就留着，不影响本次生成 */
                }
            });
        }
    }

    /** 公告正文区：从 news 容器开始，到页脚「微信公众号」之前，页脚图标不算分段表 */
    private String newsBody(String html) {
        String body = html;
        int at = html.indexOf("class=\"news\"");
        if (at > 0) body = html.substring(at);
        int stop = body.indexOf("微信公众号");
        if (stop > 0) body = body.substring(0, stop);
        return body;
    }

    /**
     * 按公告里的类别标题切段：考试院把分段表按「一、理工农医类 / 二、非理工农医类 / 三、英语类 /
     * 四、艺体类 / 五、退役大学生士兵」分节贴图，图片本身不带标题（识别过抬头，只有分数/人数/累计人数），
     * 类别只能从这一层的 <p> 标题里取。
     *
     * <p>做法：先把 img 替换成 @@IMG:地址 占位，再按 </p> 断行剥标签，最后顺着行读——
     * 遇到「一、xxx」这种短标题就记成当前类别，遇到占位就是这张图属于当前类别。
     */
    private List<SectionSrc> parseSections(String html, String base) {
        String body = newsBody(html);
        StringBuilder sb = new StringBuilder(body.length());
        Matcher m = IMG_SRC.matcher(body);
        int last = 0;
        while (m.find()) {
            sb.append(body, last, m.start());
            String abs = absolutize(base, m.group(1));
            if (abs != null) sb.append("\n@@IMG:").append(abs).append('\n');
            last = m.end();
        }
        sb.append(body.substring(last));

        String text = sb.toString()
                .replaceAll("(?i)</p>", "\n")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ");

        List<String> srcs = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        String cur = "";
        String pending = null;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("@@IMG:")) {
                String src = line.substring("@@IMG:".length()).trim();
                if (pending != null) {
                    cur = pending;
                    pending = null;
                }
                if (src.startsWith("http")) {
                    srcs.add(src);
                    tags.add(cur);
                }
                continue;
            }
            String t = line.replaceAll("\\s+", " ").trim();
            if (isHeading(t)) {
                pending = t;
                continue;
            }
            // 「五、退役大学生兵」后面单独一行「类」这种断行，补回标题里
            if (pending != null && t.length() <= 6) {
                pending = pending + t;
            }
        }

        List<SectionSrc> out = new ArrayList<>();
        for (int i = 0; i < srcs.size(); i++) {
            String tag = tags.get(i);
            if (!out.isEmpty() && out.get(out.size() - 1).title().equals(tag)) {
                out.get(out.size() - 1).srcs().add(srcs.get(i));
            } else {
                out.add(new SectionSrc(tag, new ArrayList<>(List.of(srcs.get(i)))));
            }
        }
        return out;
    }

    private static boolean isHeading(String line) {
        return line.length() <= 30 && line.matches("^[一二三四五六七八九十]+、.+");
    }

    /** 公告原话 → 前端切换用的短标签 */
    private static String labelOf(String title) {
        if (title == null || title.isBlank()) return "全部";
        String t = title.replaceAll("^[一二三四五六七八九十]+、", "");
        if (t.contains("非理工")) return "非理工农医类";
        if (t.contains("理工")) return "理工农医类";
        if (t.contains("英语")) return "英语类";
        if (t.contains("艺体")) return "艺体类";
        if (t.contains("退役")) return "退役大学生士兵";
        return t;
    }

    /** 这一段分段表适用的招生类型 */
    private static String batchOf(String label) {
        return "退役大学生士兵".equals(label) ? "退役大学生士兵" : "普通 / 建档立卡";
    }

    /**
     * 在表格图上方压一条窄标题带（类别名 + 招生类型），而不是单开一整页。
     *
     * <p>单开整页会在 PDF 里留下半页空白、标题也被放大得夸张；压在表上面就跟官网排版一样，
     * 导出后翻到哪一段一眼能看出是文理还是艺体，又不浪费页。
     *
     * <p>用 Java2D 画（中文字形交给系统字体），整张再走 {@link #addPage} 铺页宽。
     */
    private BufferedImage withBand(BufferedImage table, String title) {
        int w = table.getWidth();
        int size = Math.max(20, Math.round(w * 0.026f));
        int band = Math.round(size * 2.5f);

        BufferedImage out = new BufferedImage(w, band + table.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, w, out.getHeight());

            // 类别名（去掉「一、」这种序号，序号在阅读器里够用了；PDF 里只留类别本身）
            String text = title.replaceAll("^[一二三四五六七八九十]+、", "");
            java.awt.Font font = new Font("SansSerif", Font.BOLD, size);
            while (size > 14 && g.getFontMetrics(font).stringWidth(text) > w * 0.68f) {
                size -= 1;
                font = new Font("SansSerif", Font.BOLD, size);
            }
            g.setColor(java.awt.Color.BLACK);
            g.setFont(font);
            int baseline = Math.round(band * 0.62f);
            g.drawString(text, 20, baseline);

            // 右侧小字：这一段适用哪种招生类型（两种都写清楚，免得把建档立卡当成单独一张表）
            g.setColor(new java.awt.Color(70, 70, 70));
            java.awt.Font small = new Font("SansSerif", Font.PLAIN, Math.round(size * 0.62f));
            g.setFont(small);
            String batch = "招生类型：" + batchOf(labelOf(title));
            int bw = g.getFontMetrics(small).stringWidth(batch);
            g.drawString(batch, w - 20 - bw, baseline);

            // 一条细线收住标题带，下面紧接原表
            g.setColor(new java.awt.Color(60, 60, 60));
            g.fillRect(20, band - 2, w - 40, 2);

            g.drawImage(table, 0, band, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** 公告正文区的图片 / 附件链接，站内相对路径统一补全成绝对地址，去重后保序 */
    private List<String> links(String html, String base, Pattern pattern) {
        String body = newsBody(html);

        Set<String> out = new LinkedHashSet<>();
        Matcher m = pattern.matcher(body);
        while (m.find()) {
            String abs = absolutize(base, m.group(1));
            if (abs != null) out.add(abs);
        }
        return new ArrayList<>(out);
    }

    private String absolutize(String base, String rawSrc) {
        String raw = rawSrc == null ? "" : rawSrc.trim();
        if (raw.isEmpty() || raw.startsWith("data:")) return null;
        try {
            String abs = URI.create(base).resolve(URI.create(raw.replace(" ", "%20"))).toString();
            return abs.startsWith("http") ? abs : null;
        } catch (Exception ex) {
            return null; // 坏链接跳过
        }
    }

    private String fetchText(String url) throws Exception {
        HttpResponse<byte[]> res = http.send(request(url, null), HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() >= 400) throw new IOException("公告页返回 HTTP " + res.statusCode());
        String ct = res.headers().firstValue("content-type").orElse("").toLowerCase();
        Charset cs = ct.contains("gb") ? Charset.forName("GB18030") : StandardCharsets.UTF_8;
        return new String(res.body(), cs);
    }

    private byte[] fetchBytes(String url, String referer) throws Exception {
        HttpResponse<byte[]> res = http.send(request(url, referer), HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() >= 400) throw new IOException("附件返回 HTTP " + res.statusCode());
        byte[] body = res.body();
        if (body.length > MAX_IMAGE_BYTES) throw new IOException("附件超过 " + MAX_IMAGE_BYTES / 1024 / 1024 + "MB");
        return body;
    }

    private HttpRequest request(String url, String referer) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(40))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) ZsbAgent/1.0")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .GET();
        if (referer != null) b.header("Referer", referer);
        return b.build();
    }
}
