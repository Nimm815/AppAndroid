package vn.edu.taskmind.task.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Persists schedule wall-clock values as SQL text so timezone settings cannot shift them. */
@Converter
public final class LocalDateTimeWallClockConverter implements AttributeConverter<LocalDateTime, String> {
    private static final DateTimeFormatter SQL_DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public String convertToDatabaseColumn(LocalDateTime value) {
        return value == null ? null : value.format(SQL_DATETIME);
    }

    @Override
    public LocalDateTime convertToEntityAttribute(String value) {
        return value == null || value.isBlank() ? null : LocalDateTime.parse(value.replace(' ', 'T'));
    }
}
