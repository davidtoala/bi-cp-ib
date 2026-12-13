package ec.com.bancointernacional.coreconnector.domain;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.util.Optional;

public final class NightWindow {

    private static final LocalTime CLOSES_AT = LocalTime.of(23, 0);
    private static final LocalTime OPENS_AT = LocalTime.of(1, 30);

    private final Clock clock;

    public NightWindow(Clock clock) {
        this.clock = clock;
    }

    public Optional<OffsetDateTime> nextOpening(CoreOperation operation) {
        if (operation != CoreOperation.TRANSFER) {
            return Optional.empty();
        }

        ZonedDateTime now = ZonedDateTime.now(clock);
        LocalTime time = now.toLocalTime();
        boolean afterClosing = !time.isBefore(CLOSES_AT);
        if (!afterClosing && !time.isBefore(OPENS_AT)) {
            return Optional.empty();
        }

        LocalDate openingDate = afterClosing ? now.toLocalDate().plusDays(1) : now.toLocalDate();
        LocalDateTime openingTime = openingDate.atTime(OPENS_AT);
        ZoneOffsetTransition transition = clock.getZone().getRules().getTransition(openingTime);
        if (transition != null && transition.isGap()) {
            return Optional.of(transition.getDateTimeAfter().atOffset(transition.getOffsetAfter()));
        }

        ZonedDateTime opening = openingTime.atZone(clock.getZone());
        if (!opening.isAfter(now)) {
            opening = opening.withLaterOffsetAtOverlap();
        }
        return Optional.of(opening.toOffsetDateTime());
    }
}
