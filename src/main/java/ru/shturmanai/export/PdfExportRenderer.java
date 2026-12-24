package ru.shturmanai.export;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.Map;

@Component
public class PdfExportRenderer {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final Color HEADER_BACKGROUND = new Color(230, 230, 230);
    private static final String APP_NAME = "Штурман AI";

    private final BaseFont regularFont;
    private final BaseFont boldFont;
    private final Path exportDir;

    public PdfExportRenderer(@Value("${app.export.dir}") String exportDirValue) {
        this.regularFont = loadFont("/fonts/DejaVuSans.ttf");
        this.boldFont = loadFont("/fonts/DejaVuSans-Bold.ttf");
        this.exportDir = Path.of(exportDirValue).toAbsolutePath().normalize();
    }

    public Path getExportDir() {
        return exportDir;
    }

    public Path render(PdfExportData data) {
        Path file = exportDir.resolve("export_" + data.tripId() + "_" + data.exportId() + ".pdf");
        Document document = new Document(PageSize.A4, 40, 40, 50, 60);
        try {
            Files.createDirectories(exportDir);
            try (OutputStream out = Files.newOutputStream(file)) {
                PdfWriter writer = PdfWriter.getInstance(document, out);
                writer.setPageEvent(new FooterEvent(new Font(regularFont, 8)));
                document.addTitle(data.title());
                document.addCreator(APP_NAME);
                document.open();
                addHeader(document, data);
                addDays(document, data);
                addBudget(document, data);
                document.close();
            }
            return file;
        } catch (IOException | DocumentException e) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // файл удалить не удалось, это не мешает сообщить об исходной ошибке
            }
            throw new IllegalStateException("Не удалось сформировать PDF: " + e.getMessage(), e);
        }
    }

    private void addHeader(Document document, PdfExportData data) throws DocumentException {
        Font title = new Font(boldFont, 18);
        Font normal = new Font(regularFont, 10);

        Paragraph heading = new Paragraph(data.title(), title);
        heading.setSpacingAfter(8);
        document.add(heading);

        document.add(new Paragraph("Город: " + data.city(), normal));
        document.add(new Paragraph("Даты: " + DATE.format(data.startDate()) + " - "
                + DATE.format(data.endDate()), normal));
        document.add(new Paragraph("Состав группы: " + data.peopleCount() + " чел.", normal));
        if (data.interests() != null && !data.interests().isEmpty()) {
            document.add(new Paragraph("Интересы: " + String.join(", ", data.interests()), normal));
        }
        document.add(new Paragraph(" ", normal));
    }

    private void addDays(Document document, PdfExportData data) throws DocumentException {
        Font dayTitle = new Font(boldFont, 13);
        Font normal = new Font(regularFont, 10);
        Font small = new Font(regularFont, 9);
        Font smallBold = new Font(boldFont, 9);

        if (data.days().isEmpty()) {
            document.add(new Paragraph("Маршрут пока не составлен.", normal));
            document.add(new Paragraph(" ", normal));
            return;
        }

        for (PdfExportData.Day day : data.days()) {
            String heading = "День " + day.number() + ", " + DATE.format(day.date());
            if (day.title() != null) {
                heading += ". " + day.title();
            }
            Paragraph dayParagraph = new Paragraph(heading, dayTitle);
            dayParagraph.setSpacingBefore(8);
            dayParagraph.setSpacingAfter(4);
            document.add(dayParagraph);

            if (day.summary() != null) {
                Paragraph summary = new Paragraph(day.summary(), small);
                summary.setSpacingAfter(4);
                document.add(summary);
            }

            if (day.points().isEmpty()) {
                document.add(new Paragraph("В этот день точек нет.", small));
                continue;
            }

            PdfPTable table = new PdfPTable(new float[]{15, 27, 25, 18, 15});
            table.setWidthPercentage(100f);
            table.setHeaderRows(1);
            table.addCell(cell("Время", smallBold, HEADER_BACKGROUND));
            table.addCell(cell("Название", smallBold, HEADER_BACKGROUND));
            table.addCell(cell("Адрес", smallBold, HEADER_BACKGROUND));
            table.addCell(cell("Дорога", smallBold, HEADER_BACKGROUND));
            table.addCell(cell("Цена на группу (оценка)", smallBold, HEADER_BACKGROUND));
            for (PdfExportData.Point point : day.points()) {
                table.addCell(cell(timeText(point), small, null));
                table.addCell(cell(point.name(), small, null));
                table.addCell(cell(point.address() == null ? "-" : point.address(), small, null));
                table.addCell(cell(point.transport() == null ? "-" : point.transport(), small, null));
                table.addCell(cell(point.cost() == null ? "Цена неизвестна" : money(point.cost()) + " руб.", small, null));
            }
            document.add(table);
            String dayTransport = dayTransportSummary(day);
            if (dayTransport != null) {
                Paragraph totals = new Paragraph(dayTransport, smallBold);
                totals.setSpacingBefore(2);
                totals.setSpacingAfter(2);
                document.add(totals);
            }
        }
    }

    /**
     * Итог дороги за день по участкам между точками: суммарное время в пути
     * и известная стоимость проезда на группу. null — если участков дороги нет.
     */
    private String dayTransportSummary(PdfExportData.Day day) {
        int minutes = 0;
        boolean hasLeg = false;
        BigDecimal cost = BigDecimal.ZERO;
        for (PdfExportData.Point point : day.points()) {
            if (point.transportMinutes() != null) {
                hasLeg = true;
                minutes += point.transportMinutes();
            }
            if (point.transportCost() != null) {
                cost = cost.add(point.transportCost());
            }
        }
        if (!hasLeg) {
            return null;
        }
        StringBuilder sb = new StringBuilder("Дорога за день: ").append(duration(minutes));
        if (cost.signum() > 0) {
            sb.append(", ").append(money(cost)).append(" руб. на группу (известная часть)");
        }
        return sb.toString();
    }

    /** 95 минут превращаются в «1 ч 35 мин», 20 — в «20 мин». */
    private String duration(int totalMinutes) {
        if (totalMinutes < 60) {
            return totalMinutes + " мин";
        }
        long hours = totalMinutes / 60;
        int rest = totalMinutes % 60;
        return rest == 0 ? hours + " ч" : hours + " ч " + rest + " мин";
    }

    private void addBudget(Document document, PdfExportData data) throws DocumentException {
        Font heading = new Font(boldFont, 13);
        Font small = new Font(regularFont, 9);
        Font smallBold = new Font(boldFont, 9);

        Paragraph title = new Paragraph("Бюджет на группу", heading);
        title.setSpacingBefore(14);
        title.setSpacingAfter(4);
        document.add(title);

        PdfPTable table = new PdfPTable(new float[]{60, 40});
        table.setWidthPercentage(60f);
        table.setHorizontalAlignment(Element.ALIGN_LEFT);
        table.addCell(cell("Общий бюджет", small, null));
        table.addCell(cell(money(data.totalBudget()) + " руб.", small, null));
        for (Map.Entry<String, BigDecimal> entry : data.byCategory().entrySet()) {
            table.addCell(cell("Расходы: " + categoryName(entry.getKey()), small, null));
            table.addCell(cell(money(entry.getValue()) + " руб.", small, null));
        }
        table.addCell(cell("Запланировано", smallBold, HEADER_BACKGROUND));
        table.addCell(cell(money(data.plannedExpenses()) + " руб.", smallBold, HEADER_BACKGROUND));
        table.addCell(cell("Остаток", smallBold, HEADER_BACKGROUND));
        table.addCell(cell(money(data.remaining()) + " руб.", smallBold, HEADER_BACKGROUND));
        document.add(table);

        if (data.remaining().signum() < 0) {
            Paragraph warning = new Paragraph("Бюджет превышен.", smallBold);
            warning.setSpacingBefore(4);
            document.add(warning);
        }
    }

    private PdfPCell cell(String text, Font font, Color background) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setPadding(4);
        if (background != null) {
            cell.setBackgroundColor(background);
        }
        return cell;
    }

    private String timeText(PdfExportData.Point point) {
        if (point.start() == null) {
            return "-";
        }
        if (point.end() == null) {
            return TIME.format(point.start());
        }
        return TIME.format(point.start()) + " - " + TIME.format(point.end());
    }

    private String categoryName(String category) {
        return switch (category) {
            case "TRANSPORT" -> "транспорт";
            case "FOOD" -> "еда";
            case "TICKETS" -> "билеты";
            case "OTHER" -> "прочее";
            default -> category;
        };
    }

    private String money(BigDecimal value) {
        String plain = value.setScale(0, RoundingMode.HALF_UP).toPlainString();
        return plain.replaceAll("\\B(?=(\\d{3})+(?!\\d))", " ");
    }

    private BaseFont loadFont(String resourcePath) {
        try (InputStream in = PdfExportRenderer.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Не найден файл шрифта " + resourcePath
                        + ". Положи его в папку src/main/resources/fonts");
            }
            byte[] bytes = in.readAllBytes();
            String name = resourcePath.substring(resourcePath.lastIndexOf('/') + 1);
            return BaseFont.createFont(name, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, bytes, null);
        } catch (IOException | DocumentException e) {
            throw new IllegalStateException("Не удалось загрузить шрифт " + resourcePath, e);
        }
    }

    private static class FooterEvent extends PdfPageEventHelper {

        private final Font font;

        FooterEvent(Font font) {
            this.font = font;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_LEFT,
                    new Phrase(APP_NAME, font), document.left(), document.bottom() - 25, 0);
            ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_RIGHT,
                    new Phrase("Страница " + writer.getPageNumber(), font), document.right(),
                    document.bottom() - 25, 0);
        }
    }
}