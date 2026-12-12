package com.pai.api.synchronization.service;

import com.pai.api.shared.application.ProcessedOperationsPort;
import com.pai.api.shared.json.JsonSerializer;
import com.pai.api.synchronization.entity.ProcessedOperationEntity;
import com.pai.api.synchronization.repository.ProcessedOperationRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Idempotencia de comandos clinicos (D3). Permite que un reenvio con el mismo
 * {@code operation_id} devuelva la respuesta original sin reprocesar.
 *
 * <p>La tabla {@code processed_operations} es compartida por los REST directos
 * y por {@code /sync/push}, y es tambien la fuente del pull: guarda la
 * institucion y el {@code payload} original de cada operacion terminada.
 *
 * <p>La serializacion JSON se delega en {@link JsonSerializer} (DRY): este
 * servicio solo orquesta la idempotencia.
 */
@Service
public class ProcessedOperationsService implements ProcessedOperationsPort {

  private final ProcessedOperationRepository repository;
  private final JsonSerializer json;
  private final org.springframework.jdbc.core.JdbcTemplate jdbc;

  public ProcessedOperationsService(ProcessedOperationRepository repository, JsonSerializer json,
      org.springframework.jdbc.core.JdbcTemplate jdbc) {
    this.repository = repository;
    this.json = json;
    this.jdbc = jdbc;
  }

  @Override
  public void lock(String operationId) {
    UUID id = parse(operationId);
    if (id == null) return;
    // El bloqueo vive hasta COMMIT/ROLLBACK de la escritura de dominio.
    jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
        rs -> { }, id.toString());
  }

  @Override
  public void validateActor(String operationId, UUID actorId) {
    var actors = jdbc.query("SELECT actor_id FROM app.audit_events WHERE client_operation_id = ?",
        (rs, n) -> rs.getObject(1, UUID.class), parse(operationId));
    if (actors.isEmpty() || actors.stream().anyMatch(actor -> !actor.equals(actorId))) {
      throw new IllegalArgumentException("operationId no pertenece al actor actual.");
    }
  }

  @Override
  public void validateIdentity(String operationId, String commandType, UUID aggregateId,
      UUID institutionId) {
    var row = repository.findById(parse(operationId)).orElseThrow();
    if (!row.getCommandType().equals(commandType) ||
        !row.getAggregateId().equals(aggregateId) ||
        !java.util.Objects.equals(row.getInstitutionId(), institutionId)) {
      throw new IllegalArgumentException("operationId ya utilizado para otra operación.");
    }
  }

  @Override
  public void validateReplay(String operationId, String commandType, UUID institutionId,
      Object payload) {
    var row = repository.findById(parse(operationId)).orElseThrow();
    if (!row.getCommandType().equals(commandType) ||
        !java.util.Objects.equals(row.getInstitutionId(), institutionId) ||
        !json.read(row.getPayload(), java.util.Map.class).equals(
             json.read(json.write(payload), java.util.Map.class))) {
      throw new IllegalArgumentException("operationId ya utilizado con otros datos.");
    }
  }

  /**
   * Devuelve la respuesta original de una operacion ya procesada, si existe.
   * Un {@code operationId} nulo/vacio o no UUID se trata como operacion nueva.
   */
  @Override
  public <T> Optional<T> find(String operationId, Class<T> type) {
    UUID id = parse(operationId);
    if (id == null) {
      return Optional.empty();
    }
    return repository.findById(id).map(entity -> json.read(entity.getResponsePayload(), type));
  }

  /**
   * Indica si el {@code operation_id} ya fue procesado con exito (idempotencia).
   */
  @Override
  public boolean exists(String operationId) {
    UUID id = parse(operationId);
    return id != null && repository.existsById(id);
  }

  /**
   * Registra la respuesta de una operacion procesada junto con su institucion y
   * el payload original del request. No hace nada si el {@code operationId} es
   * nulo, vacio o no UUID (camino sin idempotencia).
   */
  @Override
  public void record(
      String operationId,
      String commandType,
      UUID aggregateId,
      UUID institutionId,
      Object payload,
      Object response) {
    UUID id = parse(operationId);
    if (id == null) {
      return;
    }
    repository.save(new ProcessedOperationEntity(
        id,
        commandType,
        aggregateId,
        institutionId,
        json.write(payload),
        json.write(response),
        Instant.now()));
  }

  private UUID parse(String operationId) {
    if (operationId == null || operationId.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(operationId.trim());
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }
}
