import '../entities/attention.dart';

abstract interface class AttentionRegistrationRepository {
  Future<Attention> registerAttention(
    String accessToken,
    String attentionId,
    Map<String, dynamic> payload,
  );
}
