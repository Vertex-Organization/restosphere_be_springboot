package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.dto.request.OpeningHoursDay;
import com.vertex.restosphere.entity.RestaurantSettings;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The admin's opening hours per weekday. Stored in restaurant_settings.weekly_hours as 7 entries
 * Monday..Sunday separated by ";", each "HH:mm-HH:mm" or "off". Without it, the old single range in
 * the opening-hours text applies to every day.
 */
public final class OpeningHours {

    /**
     * Minutes from local midnight; closeMinutes is past 1440 when the day closes after midnight.
     */
    public record Day(DayOfWeek day, boolean open, int openMinutes, int closeMinutes) {}

    static final String OFF = "off";
    private static final Pattern TIME = Pattern.compile("(\\d{2}):(\\d{2})");
    private static final String[] SHORT = {"T2", "T3", "T4", "T5", "T6", "T7", "CN"};
    private static final String[] LONG = {
        "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy", "Chủ Nhật"
    };

    private OpeningHours() {}

    /** Hours for every weekday, Monday first; null = no limit configured. */
    public static List<Day> week(RestaurantSettings s) {
        var weekly = parse(s.getWeeklyHours());
        if (weekly != null) return weekly;
        var legacy = ReservationWorkflowImpl.openingMinutes(s.getOpeningHours());
        if (legacy == null) return null;
        var days = new ArrayList<Day>();
        for (var d : DayOfWeek.values()) days.add(new Day(d, true, legacy[0], legacy[1]));
        return days;
    }

    /** The shift that starts on this weekday; null = no limit configured. */
    public static Day on(RestaurantSettings s, DayOfWeek day) {
        var week = week(s);
        return week == null ? null : week.get(day.getValue() - 1);
    }

    /** Null when blank or not 7 readable entries. */
    public static List<Day> parse(String stored) {
        if (stored == null || stored.isBlank()) return null;
        var parts = stored.split(";", -1);
        if (parts.length != 7) return null;
        var days = new ArrayList<Day>();
        for (int i = 0; i < 7; i++) {
            var day = DayOfWeek.of(i + 1);
            var part = parts[i].strip();
            if (part.equals(OFF)) {
                days.add(new Day(day, false, 0, 0));
                continue;
            }
            var range = part.split("-", -1);
            if (range.length != 2) return null;
            var parsed = range(day, range[0], range[1]);
            if (parsed == null) return null;
            days.add(parsed);
        }
        return days;
    }

    public static String store(List<Day> days) {
        return String.join(
                ";",
                days.stream()
                        .map(
                                d ->
                                        d.open()
                                                ? hhmm(d.openMinutes())
                                                        + "-"
                                                        + hhmm(d.closeMinutes())
                                                : OFF)
                        .toList());
    }

    /**
     * Checks the admin's 7 days; throws IllegalArgumentException with a Vietnamese message the
     * admin page can show as is.
     */
    public static List<Day> fromRequest(List<OpeningHoursDay> input) {
        if (input.size() != 7)
            throw new IllegalArgumentException("Giờ mở cửa phải có đủ 7 ngày trong tuần.");
        var byDay = new Day[7];
        for (var in : input) {
            if (in == null || in.dayOfWeek() < 1 || in.dayOfWeek() > 7)
                throw new IllegalArgumentException("Ngày trong tuần không hợp lệ.");
            var day = DayOfWeek.of(in.dayOfWeek());
            if (byDay[in.dayOfWeek() - 1] != null)
                throw new IllegalArgumentException(name(day) + " bị lặp lại.");
            Day parsed;
            if (!in.open()) {
                parsed = new Day(day, false, 0, 0);
            } else {
                parsed = range(day, in.openTime(), in.closeTime());
                if (parsed == null)
                    throw new IllegalArgumentException(
                            name(day) + ": giờ mở và giờ đóng phải có dạng HH:mm, ví dụ 10:00.");
                if (parsed.closeMinutes() - parsed.openMinutes()
                        < ReservationWorkflowImpl.SITTING_MINUTES)
                    throw new IllegalArgumentException(
                            name(day)
                                    + ": cần mở cửa ít nhất "
                                    + ReservationWorkflowImpl.SITTING_MINUTES / 60
                                    + " giờ để nhận được một lượt khách.");
            }
            byDay[in.dayOfWeek() - 1] = parsed;
        }
        var days = List.of(byDay);
        if (days.stream().noneMatch(Day::open))
            throw new IllegalArgumentException("Nhà hàng phải mở cửa ít nhất một ngày trong tuần.");
        return days;
    }

    /** "T2 - T6: 10:00 - 22:00 · T7, CN: 09:00 - 23:00", or "10:00 - 22:00 hằng ngày". */
    public static String summary(List<Day> days) {
        var groups = new ArrayList<String>();
        int i = 0;
        while (i < 7) {
            int j = i;
            while (j + 1 < 7 && same(days.get(j + 1), days.get(i))) j++;
            String hours = label(days.get(i));
            if (i == 0 && j == 6) return days.get(0).open() ? hours + " hằng ngày" : "Tạm nghỉ";
            String span =
                    i == j
                            ? SHORT[i]
                            : j == i + 1 ? SHORT[i] + ", " + SHORT[j] : SHORT[i] + " - " + SHORT[j];
            groups.add(span + ": " + hours);
            i = j + 1;
        }
        return String.join(" · ", groups);
    }

    public static List<OpeningHoursDay> toResponse(List<Day> days) {
        if (days == null) return List.of();
        return days.stream()
                .map(
                        d ->
                                new OpeningHoursDay(
                                        d.day().getValue(),
                                        d.open(),
                                        d.open() ? hhmm(d.openMinutes()) : "",
                                        d.open() ? hhmm(d.closeMinutes()) : ""))
                .toList();
    }

    public static String name(DayOfWeek day) {
        return LONG[day.getValue() - 1];
    }

    public static String label(Day d) {
        return d.open() ? hhmm(d.openMinutes()) + " - " + hhmm(d.closeMinutes()) : "nghỉ";
    }

    /** Wall-clock "HH:mm"; 1440 is "24:00", past it the next morning. */
    static String hhmm(int minutes) {
        int m = minutes == 1440 ? minutes : minutes % 1440;
        return String.format("%02d:%02d", m / 60, m % 60);
    }

    private static boolean same(Day a, Day b) {
        return a.open() == b.open()
                && (!a.open()
                        || (a.openMinutes() == b.openMinutes()
                                && a.closeMinutes() == b.closeMinutes()));
    }

    private static Day range(DayOfWeek day, String openText, String closeText) {
        Integer open = minutes(openText), close = minutes(closeText);
        if (open == null || close == null || open >= 1440) return null;
        return new Day(day, true, open, close <= open ? close + 1440 : close);
    }

    private static Integer minutes(String text) {
        if (text == null) return null;
        var m = TIME.matcher(text.strip());
        if (!m.matches()) return null;
        int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
        if (min >= 60 || h > 24 || (h == 24 && min > 0)) return null;
        return h * 60 + min;
    }
}
