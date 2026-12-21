import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tu_vacuna_pai/features/attentions/data/campaign_repository.dart';
import 'package:tu_vacuna_pai/features/attentions/presentation/widgets/campaign_choice_card.dart';

VaccinatorCampaign campaign(
  String id, {
  String from = '2026-12-20',
  String to = '2026-12-22',
  String status = 'ACTIVE',
  List<CampaignPlace> places = const [],
}) => VaccinatorCampaign(
  id: id,
  name: 'Jornada $id',
  startsOn: from,
  endsOn: to,
  status: status,
  places: places,
);

void main() {
  final day = DateTime(2026, 12, 21, 23, 59);

  test('solo admite jornadas activas en sus fechas, inclusivas', () {
    expect(campaign('a').admits(DateTime(2026, 12, 20)), isTrue);
    expect(campaign('a').admits(DateTime(2026, 12, 22, 23, 59)), isTrue);
    expect(campaign('a').admits(DateTime(2026, 12, 23)), isFalse);
    expect(campaign('a', status: 'FINISHED').admits(day), isFalse);
  });

  test('sin jornadas no pregunta; la primera vez siempre pregunta', () {
    final none = CampaignRepository.resolve(const [], null, day);
    expect(none!.toAttention(), isEmpty);
    expect(CampaignRepository.resolve([campaign('a')], null, day), isNull);
  });

  test('recuerda la elección hasta que la jornada deja de aplicar', () {
    const choice = CampaignChoice(campaignId: 'a', offered: {'a'});
    expect(
      CampaignRepository.resolve([campaign('a')], choice, day)!.toAttention(),
      {'campaignId': 'a'},
    );
    expect(
      CampaignRepository.resolve(
        [campaign('a')],
        choice,
        DateTime(2026, 12, 23),
      ),
      isNull,
    );
    expect(
      CampaignRepository.resolve(
        [campaign('a', status: 'FINISHED')],
        choice,
        day,
      ),
      isNull,
    );
  });

  test('«Sin jornada» se recuerda hasta que aparece otra', () {
    const choice = CampaignChoice(offered: {'a'});
    expect(CampaignRepository.resolve([campaign('a')], choice, day), choice);
    expect(
      CampaignRepository.resolve([campaign('a'), campaign('b')], choice, day),
      isNull,
    );
  });

  test('un lugar retirado se vuelve a preguntar', () {
    const choice = CampaignChoice(campaignId: 'a', placeId: 'p');
    const place = CampaignPlace(id: 'p', name: 'P');
    expect(
      CampaignRepository.resolve(
        [
          campaign('a', places: const [place]),
        ],
        choice,
        day,
      )!.toAttention(),
      {'campaignId': 'a', 'campaignPlaceId': 'p'},
    );
    expect(CampaignRepository.resolve([campaign('a')], choice, day), isNull);
  });

  test('propone el lugar solo si no hay duda', () {
    const a = CampaignPlace(id: 'a', name: 'A', mine: true);
    const b = CampaignPlace(id: 'b', name: 'B', mine: true);
    const c = CampaignPlace(id: 'c', name: 'C');
    String? suggested(List<CampaignPlace> places) =>
        CampaignRepository.suggestPlace(campaign('x', places: places))?.id;
    expect(suggested(const [a, c]), 'a');
    expect(suggested(const [c]), 'c');
    expect(suggested(const [a, b]), isNull);
    expect(suggested(const []), isNull);
  });

  test('conserva la copia local completa', () {
    const place = CampaignPlace(
      id: 'p',
      name: 'P',
      municipalityName: 'M',
      mine: true,
    );
    final json = campaign('a', places: const [place]).toJson();
    expect(VaccinatorCampaign.fromJson(json).toJson(), json);
  });

  testWidgets('permite elegir «Otro lugar» y no exige un lugar conocido', (
    tester,
  ) async {
    CampaignChoice? result;
    await tester.pumpWidget(
      MaterialApp(
        home: Builder(
          builder: (context) => TextButton(
            onPressed: () async => result = await showCampaignChoice(
              context,
              campaigns: [
                campaign(
                  'a',
                  places: const [
                    CampaignPlace(id: 'p', name: 'P'),
                    CampaignPlace(id: 'q', name: 'Q'),
                  ],
                ),
              ],
            ),
            child: const Text('abrir'),
          ),
        ),
      ),
    );
    await tester.tap(find.text('abrir'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Jornada a'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Confirmar'));
    await tester.pumpAndSettle();
    expect(result, isNull, reason: 'falta el lugar');
    await tester.tap(find.text('Otro lugar'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Confirmar'));
    await tester.pumpAndSettle();
    expect(result!.toAttention(), {'campaignId': 'a'});
    expect(result!.offered, {'a'});
  });
}
