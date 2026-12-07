import 'package:flutter/material.dart';

import 'features/inventory/presentation/inventory_controller.dart';
import 'features/inventory/data/clinical_lot_repository.dart';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:supabase_flutter/supabase_flutter.dart';

import 'app/app.dart';
import 'app/config/app_config.dart';
import 'core/auth/session_manager.dart';
import 'core/network/api_client.dart';
import 'core/network/network_info.dart';
import 'core/storage/app_database.dart';
import 'core/synchronization/clinical_offline_repository.dart';
import 'core/synchronization/sync_engine.dart';
import 'core/synchronization/sync_outbox.dart';
import 'core/synchronization/sync_scheduler.dart';
import 'core/synchronization/sync_status_controller.dart';
import 'features/admin/application/use_cases/list_institution_admins.dart';
import 'features/admin/data/admin_repository_impl.dart';
import 'features/admin/domain/use_cases/clone_catalog_to_institution.dart';
import 'features/admin/domain/use_cases/create_institution.dart';
import 'features/admin/domain/use_cases/create_institution_admin.dart';
import 'features/admin/domain/use_cases/list_institutions.dart';
import 'features/admin/domain/use_cases/update_institution_config.dart';
import 'features/admin/presentation/admin_controller.dart';
import 'features/auth/data/local_session_store.dart';
import 'features/auth/data/supabase_auth_repository.dart';
import 'features/users/application/use_cases/update_user.dart';
import 'features/users/data/users_repository_impl.dart';
import 'features/users/domain/use_cases/create_vaccinator.dart';
import 'features/users/domain/use_cases/list_users.dart';
import 'features/users/presentation/users_controller.dart';
import 'features/catalogs/application/catalog_warmup.dart';
import 'features/catalogs/data/catalog_repository_impl.dart';
import 'features/catalogs/domain/use_cases/catalog_use_cases.dart';
import 'features/catalogs/presentation/catalog_controller.dart';
import 'features/patients/data/patients_repository_impl.dart';
import 'features/patients/domain/use_cases/create_patient.dart';
import 'features/patients/domain/use_cases/patient_profile_use_cases.dart';
import 'features/patients/domain/use_cases/search_patient.dart';
import 'features/patients/presentation/patient_detail_controller.dart';
import 'features/attentions/data/attentions_repository_impl.dart';
import 'features/attentions/domain/use_cases/attentions_use_cases.dart';
import 'features/attentions/presentation/attention_controller.dart';
import 'features/attentions/presentation/history_controller.dart';
import 'features/dashboard/data/metrics_repository_impl.dart';
import 'features/dashboard/domain/use_cases/get_metrics_summary.dart';
import 'features/dashboard/presentation/metrics_controller.dart';
import 'features/dashboard/presentation/statistics_controller.dart';
import 'features/dashboard/data/statistics_repository_impl.dart';
import 'features/reports/data/reports_repository_impl.dart';
import 'features/reports/presentation/export_report_controller.dart';
import 'features/geography/geography_controller.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();

  await Supabase.initialize(
    url: AppConfig.supabaseUrl,
    publishableKey: AppConfig.supabasePublishableKey,
  );

  final secureStorage = const FlutterSecureStorage();
  final apiClient = ApiClient(baseUrl: AppConfig.apiBaseUrl);
  final sessionManager = SessionManager(secureStorage);
  final networkInfo = ConnectivityNetworkInfo();
  final appDatabase = await AppDatabase.open(secureStorage);
  final localSessionStore = LocalSessionStore(appDatabase);
  final syncOutbox = SyncOutboxRepository(appDatabase);
  final clinicalLots = ClinicalLotRepository(appDatabase, apiClient);
  final catalogRepository = CatalogRepositoryImpl(apiClient, appDatabase);
  final authRepository = SupabaseAuthRepository(
    apiClient,
    sessionManager,
    localSessionStore,
    networkInfo,
  );
  final syncEngine = SyncEngine(
    networkInfo: networkInfo,
    apiClient: apiClient,
    outbox: syncOutbox,
    database: appDatabase,
    sessionManager: sessionManager,
    refreshSession: () async {
      final session = await sessionManager.loadSession();
      if (session != null && !session.expiresAt.isAfter(DateTime.now())) {
        await authRepository.restoreSession();
      }
    },
    refreshLocalCatalogs: (token) async {
      await catalogRepository.refreshEffectiveCatalog(token);
      await clinicalLots.refresh(token);
    },
  );
  final syncStatusController = SyncStatusController(
    networkInfo: networkInfo,
    outbox: syncOutbox,
    engine: syncEngine,
  );
  final syncScheduler = SyncScheduler(
    engine: syncEngine,
    networkInfo: networkInfo,
    onAfterSync: syncStatusController.refresh,
  );
  final clinicalOfflineRepository = ClinicalOfflineRepository(
    database: appDatabase,
    outboxRepository: syncOutbox,
  );

  final adminRepository = AdminRepositoryImpl(apiClient);
  final adminController = AdminController(
    sessionManager: sessionManager,
    createInstitution: CreateInstitution(adminRepository),
    listInstitutions: ListInstitutions(adminRepository),
    createInstitutionAdmin: CreateInstitutionAdmin(adminRepository),
    updateInstitutionConfig: UpdateInstitutionConfig(adminRepository),
    listInstitutionAdmins: ListInstitutionAdmins(
      repository: adminRepository,
      listInstitutions: ListInstitutions(adminRepository),
    ),
    cloneCatalogToInstitution: CloneCatalogToInstitution(adminRepository),
  );

  final usersRepository = UsersRepositoryImpl(apiClient, appDatabase);
  final usersController = UsersController(
    sessionManager: sessionManager,
    createVaccinator: CreateVaccinator(usersRepository),
    listUsers: ListUsers(usersRepository),
    updateUser: UpdateUser(usersRepository),
  );
  final catalogController = CatalogController(
    sessionManager: sessionManager,
    repository: catalogRepository,
    listVaccines: ListVaccines(catalogRepository),
    saveVaccine: SaveVaccine(catalogRepository),
    toggle: ToggleInstitutionVaccine(catalogRepository),
    listAvailableVaccines: ListAvailableInstitutionVaccines(catalogRepository),
  );
  final catalogWarmup = CatalogWarmup(
    sessionManager: sessionManager,
    repository: catalogRepository,
  );

  final patientsRepository = PatientsRepositoryImpl(apiClient);
  final attentionsRepository = AttentionsRepositoryImpl(apiClient);
  final attentionController = AttentionController(
    sessionManager: sessionManager,
    searchPatient: SearchPatient(patientsRepository),
    createPatient: CreatePatient(patientsRepository),
    listEffectiveCatalog: ListEffectiveCatalog(catalogRepository),
    listCountries: ListCountries(catalogRepository),
    listDepartments: ListDepartments(catalogRepository),
    listMunicipalities: ListMunicipalities(catalogRepository),
    listReferenceCatalogs: ListReferenceCatalogs(catalogRepository),
    listInsurers: ListInsurers(catalogRepository),
    createAttention: CreateAttention(attentionsRepository),
    updateAttention: UpdateAttention(attentionsRepository),
    registerDose: RegisterDose(attentionsRepository),
    completeAttention: CompleteAttention(attentionsRepository),
    cancelAttention: CancelAttention(attentionsRepository),
    cancelDose: CancelDose(attentionsRepository),
    listPatientAttentions: ListPatientAttentions(attentionsRepository),
    offlineRepository: clinicalOfflineRepository,
    lotRepository: clinicalLots,
  );
  final historyController = HistoryController(
    sessionManager: sessionManager,
    api: apiClient,
    database: appDatabase,
    searchPatient: SearchPatient(patientsRepository),
    listPatientAttentions: ListPatientAttentions(attentionsRepository),
    listReferenceCatalogs: ListReferenceCatalogs(catalogRepository),
  );
  final patientDetailController = PatientDetailController(
    sessionManager: sessionManager,
    getPatient: GetPatient(patientsRepository),
    updateDemographics: UpdatePatientDemographics(patientsRepository),
    updateContact: UpdatePatientContact(patientsRepository),
    updateMedicalHistories: UpdatePatientMedicalHistories(patientsRepository),
    listCountries: ListCountries(catalogRepository),
    listDepartments: ListDepartments(catalogRepository),
    listMunicipalities: ListMunicipalities(catalogRepository),
    listPatientAttentions: ListPatientAttentions(attentionsRepository),
    database: appDatabase,
    offlineRepository: clinicalOfflineRepository,
  );
  final metricsController = MetricsController(
    sessionManager: sessionManager,
    getSummary: GetMetricsSummary(
      MetricsRepositoryImpl(
        api: apiClient,
        database: appDatabase,
        outbox: syncOutbox,
      ),
    ),
  );
  final statisticsController = StatisticsController(
    sessionManager: sessionManager,
    repository: StatisticsRepositoryImpl(api: apiClient, database: appDatabase),
  );
  final exportReportController = ExportReportController(
    sessionManager: sessionManager,
    repository: ReportsRepositoryImpl(api: apiClient, database: appDatabase),
  );

  runApp(
    TuVacunaApp(
      authRepository: authRepository,
      adminController: adminController,
      usersController: usersController,
      catalogController: catalogController,
      inventoryController: InventoryController(
        sessionManager: sessionManager,
        api: apiClient,
        renewSession: () async {
          await authRepository.restoreSession();
        },
      ),
      catalogWarmup: catalogWarmup,
      attentionController: attentionController,
      historyController: historyController,
      patientDetailController: patientDetailController,
      networkInfo: networkInfo,
      syncStatusController: syncStatusController,
      clinicalOfflineRepository: clinicalOfflineRepository,
      metricsController: metricsController,
      statisticsController: statisticsController,
      exportReportController: exportReportController,
      geographyController: GeographyController(
        api: apiClient,
        sessionManager: sessionManager,
      ),
    ),
  );

  syncScheduler.start();
}
