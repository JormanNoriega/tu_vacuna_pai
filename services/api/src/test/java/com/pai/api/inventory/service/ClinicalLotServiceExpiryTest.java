package com.pai.api.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pai.api.attentions.dto.RegisterDoseRequest;
import com.pai.api.identity.service.DataScope;
import com.pai.api.identity.service.IdentityService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * El vencimiento del lote se juzga con la fecha local de Colombia, igual que el despacho. Desde la
 * etapa 3 un lote vencido no rechaza la dosis (ya se aplicó): se marca para la incidencia crítica.
 */
class ClinicalLotServiceExpiryTest {
  private static final LocalDate EXPIRY = LocalDate.of(2026, 12, 20);

  private final UUID institution = UUID.randomUUID();
  private final UUID vaccine = UUID.randomUUID();
  private final UUID lot = UUID.randomUUID();
  private JdbcTemplate db;
  private ClinicalLotService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    db = mock(JdbcTemplate.class);
    when(db.query(anyString(), any(RowMapper.class), eq(institution), eq(lot)))
        .thenReturn(List.of(new ClinicalLotService.Lot(lot, vaccine, "LOT-1", "Maker", EXPIRY)));
    service = new ClinicalLotService(db, mock(IdentityService.class), new DataScope());
  }

  @Test
  void acceptsDoseAppliedInTheEveningOfTheExpiryDateInBogota() {
    // 20:00 en Bogotá del día de vencimiento = 01:00 UTC del día siguiente.
    var request = dose(Instant.parse("2026-12-21T01:00:00Z"));

    var reference = service.resolve(UUID.randomUUID(), institution, request);
    assertThat(reference.lotId()).isEqualTo(lot);
    assertThat(reference.inventoryLotId()).isEqualTo(lot);
    assertThat(reference.expired()).isFalse();
  }

  @Test
  void flagsWithoutRejectingDoseAppliedOnTheDayAfterExpiryInBogota() {
    // 00:30 en Bogotá del día siguiente al vencimiento.
    var request = dose(Instant.parse("2026-12-21T05:30:00Z"));

    var reference = service.resolve(UUID.randomUUID(), institution, request);
    assertThat(reference.inventoryLotId()).isEqualTo(lot);
    assertThat(reference.expired()).isTrue();
  }

  @Test
  void stillRequiresTheApplicationDate() {
    assertThatThrownBy(() -> service.resolve(UUID.randomUUID(), institution, dose(null)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private RegisterDoseRequest dose(Instant appliedAt) {
    return new RegisterDoseRequest(vaccine, UUID.randomUUID(), null, appliedAt, lot, "LOT-1",
        null, null, null, null, null, null, null, null);
  }
}
