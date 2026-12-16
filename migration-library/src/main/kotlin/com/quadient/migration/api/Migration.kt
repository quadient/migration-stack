package com.quadient.migration.api

import com.quadient.migration.api.repository.*
import com.quadient.migration.service.LocalStorage
import com.quadient.migration.service.ContentCollector
import com.quadient.migration.service.RefCollector
import com.quadient.migration.service.ReferenceValidator
import com.quadient.migration.service.Storage
import com.quadient.migration.service.StylesValidator
import com.quadient.migration.service.deploy.CaApiClient
import com.quadient.migration.service.deploy.DeployClient
import com.quadient.migration.service.deploy.DesignerDeployClient
import com.quadient.migration.service.deploy.EvolveDeployClient
import com.quadient.migration.service.deploy.InteractiveDeployClient
import com.quadient.migration.service.deploy.utility.DesignerFileNameValidator
import com.quadient.migration.service.deploy.utility.EvolveFileNameValidator
import com.quadient.migration.service.deploy.utility.InteractiveFileNameValidator
import com.quadient.migration.service.deploy.utility.MetadataValidatorImpl
import com.quadient.migration.service.deploy.utility.FileNameValidator
import com.quadient.migration.service.deploy.utility.PostProcessImpl
import com.quadient.migration.service.inspirebuilder.DesignerDocumentObjectBuilder
import com.quadient.migration.service.DesignerIcmDataCache
import com.quadient.migration.service.DesignerResourcePathProvider
import com.quadient.migration.service.EvolveIcmDataCache
import com.quadient.migration.service.EvolveResourcePathProvider
import com.quadient.migration.service.IcmDataCache
import com.quadient.migration.service.inspirebuilder.InteractiveDocumentObjectBuilder
import com.quadient.migration.service.InteractiveIcmDataCache
import com.quadient.migration.service.InteractiveResourcePathProvider
import com.quadient.migration.service.PreviewProvider
import com.quadient.migration.service.ResourcePathProvider
import com.quadient.migration.service.deploy.utility.ConflictDetectorImpl
import com.quadient.migration.service.deploy.utility.DeployOrderImpl
import com.quadient.migration.service.deploy.utility.RefInheritanceServiceImpl
import com.quadient.migration.service.deploy.utility.ProgressReporterImpl
import com.quadient.migration.service.inspirebuilder.InspireDocumentObjectBuilder
import com.quadient.migration.service.inspirebuilder.BaseTemplateContentResolver
import com.quadient.migration.service.inspirebuilder.InspireBaseTemplateBuilder
import com.quadient.migration.service.inspirebuilder.InspireVariableStructureBuilder
import com.quadient.migration.service.inspirebuilder.DesignerDisplayRuleBuilder
import com.quadient.migration.service.inspirebuilder.EvolveDisplayRuleBuilder
import com.quadient.migration.service.inspirebuilder.InspireDisplayRuleBuilder
import com.quadient.migration.service.inspirebuilder.InteractiveDisplayRuleBuilder
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.service.ipsclient.Version
import com.quadient.migration.service.ipsclient.display
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import okhttp3.OkHttpClient
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.koin.core.KoinApplication
import org.koin.dsl.bind
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import com.quadient.migration.tools.logger
import org.koin.plugin.module.dsl.single
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class Migration(val config: MigConfig, val projectConfig: ProjectConfig) {
    private val logger by logger()
    private val projectName = ProjectName(projectConfig.name)

    private val designerModule = module {
        single<DesignerDeployClient>() bind DeployClient::class
        single<DesignerResourcePathProvider>() bind ResourcePathProvider::class
        single<DesignerFileNameValidator>() bind FileNameValidator::class
        single<DesignerIcmDataCache>() bind IcmDataCache::class
        single<DesignerDocumentObjectBuilder>() bind InspireDocumentObjectBuilder::class
        single<DesignerDisplayRuleBuilder>() bind InspireDisplayRuleBuilder::class
    }

    private val evolveModule = module {
        single<EvolveDeployClient>() bind DeployClient::class
        single<EvolveResourcePathProvider>() bind ResourcePathProvider::class
        single<EvolveFileNameValidator>() bind FileNameValidator::class
        single<EvolveIcmDataCache>() bind IcmDataCache::class
        single<InteractiveDocumentObjectBuilder>() bind InspireDocumentObjectBuilder::class
        single<EvolveDisplayRuleBuilder>() bind InspireDisplayRuleBuilder::class
        single<CaApiClient>()
    }

    private val interactiveModule = module {
        single<InteractiveDeployClient>() bind DeployClient::class
        single<InteractiveResourcePathProvider>() bind ResourcePathProvider::class
        single<InteractiveFileNameValidator>() bind FileNameValidator::class
        single<InteractiveIcmDataCache>() bind IcmDataCache::class
        single<InteractiveDocumentObjectBuilder>() bind InspireDocumentObjectBuilder::class
        single<InteractiveDisplayRuleBuilder>() bind InspireDisplayRuleBuilder::class
    }

    private val migrationModule = module {
        single<ProjectConfig> { projectConfig }
        single<MigConfig> { config }
        single<ProjectName> { projectName }
        single<InspireOutput> { projectConfig.inspireOutput }

        single<IpsService> { IpsService(config.inspireConfig.ipsConfig) }
        single<IcmClient> { get<IpsService>() }
        single<Storage> { get<LocalStorage>() }
        single<OkHttpClient> {
            OkHttpClient.Builder()
                .callTimeout(config.inspireConfig.evolveConfig?.callTimeoutMs ?: 10_000, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        single<VariableRepository>()
        single<DocumentObjectRepository>()
        single<TextStyleRepository>()
        single<ParagraphStyleRepository>()
        single<VariableStructureRepository>()
        single<DisplayRuleRepository>()
        single<BaseTemplateRepository>()
        single<ImageRepository>()
        single<AttachmentRepository>()
        single<StatusTrackingRepository>()
        single<MappingRepository>()

        single<LocalStorage>()

        single<MetadataValidatorImpl>()
        single<PostProcessImpl>()
        single<ProgressReporterImpl>()
        single<ConflictDetectorImpl>()
        single<DeployOrderImpl>()
        single<RefInheritanceServiceImpl>()

        single<ReferenceValidator>()
        single<StylesValidator>()
        single<RefCollector>()
        single<ContentCollector>()
        single<PreviewProvider>()
        single<InspireVariableStructureBuilder>()
        single<InspireBaseTemplateBuilder>()
        single<BaseTemplateContentResolver>()
    }

    private val koinApp: KoinApplication = when (projectConfig.inspireOutput) {
        InspireOutput.Interactive -> koinApplication { modules(interactiveModule, migrationModule) }
        InspireOutput.Designer -> koinApplication { modules(designerModule, migrationModule) }
        InspireOutput.Evolve -> koinApplication { modules(evolveModule, migrationModule) }
    }

    private val koin = koinApp.koin

    val repositories = mutableListOf<Repository<*>>()

    val variableRepository: VariableRepository by lazy { koin.get() }
    val documentObjectRepository: DocumentObjectRepository by lazy { koin.get() }
    val textStyleRepository: TextStyleRepository by lazy { koin.get() }
    val paragraphStyleRepository: ParagraphStyleRepository by lazy { koin.get() }
    val variableStructureRepository: VariableStructureRepository by lazy { koin.get() }
    val displayRuleRepository: DisplayRuleRepository by lazy { koin.get() }
    val baseTemplateRepository: BaseTemplateRepository by lazy { koin.get() }
    val imageRepository: ImageRepository by lazy { koin.get() }
    val attachmentRepository: AttachmentRepository by lazy { koin.get() }
    val statusTrackingRepository: StatusTrackingRepository by lazy { koin.get() }
    val mappingRepository: MappingRepository by lazy { koin.get() }

    val icmClient: IcmClient by lazy { koin.get() }
    val ipsService: IpsService by lazy { koin.get() }
    val deployClient: DeployClient by lazy { koin.get() }
    val referenceValidator: ReferenceValidator by lazy { koin.get() }
    val stylesValidator: StylesValidator by lazy { koin.get() }
    val referenceCollector: RefCollector by lazy { koin.get() }
    val contentCollector: ContentCollector by lazy { koin.get() }
    val pathProvider: ResourcePathProvider by lazy { koin.get() }
    val previewProvider: PreviewProvider by lazy { koin.get() }
    val storage: Storage by lazy { koin.get() }
    val displayRuleBuilder: InspireDisplayRuleBuilder by lazy { koin.get() }


    init {
        val sharedDatabase = sharedDatabases.computeIfAbsent(config.dbConfig, ::SharedDatabase)

        Flyway.configure()
            .dataSource(sharedDatabase.dataSource)
            .locations("classpath:com/quadient/migration/persistence/upgrade")
            .load()
            .migrate()

        TransactionManager.defaultDatabase = sharedDatabase.database

        repositories.add(variableRepository)
        repositories.add(documentObjectRepository)
        repositories.add(textStyleRepository)
        repositories.add(paragraphStyleRepository)
        repositories.add(variableStructureRepository)
        repositories.add(displayRuleRepository)
        repositories.add(baseTemplateRepository)
        repositories.add(imageRepository)
        repositories.add(attachmentRepository)

        logger.debug("Setting up shutdown hook for IPS service")
        Runtime.getRuntime().addShutdownHook(Thread {
                val version = ipsService.client.version
                if (version != null) {
                    if (version.isSupportedMajorVersion() && !version.isSupportedVersion()) {
                        logger.warn("""
                            
                            ************************************************************
                            *                                                          *
                            * WARNING: Connected to unsupported IPS version $version *
                            *                                                          *
                            ************************************************************
                            """.trimIndent()
                        )
                        logger.warn(
                            "Supported IPS versions are: ${
                                Version.SUPPORTED_VERSION_RANGES.joinToString(
                                    prefix = "[",
                                    postfix = "]"
                                ) { it.display() }
                            }"
                        )
                    }
                }

                logger.trace("Shutdown hook triggered, closing IPS service connections")
                ipsService.close()
            }
        )

        logger.debug("Migration initialized")
    }

    companion object {
        private val sharedDatabases = ConcurrentHashMap<DbConfig, SharedDatabase>()
    }
}

private class SharedDatabase(dbConfig: DbConfig) {
    val dataSource = HikariDataSource(HikariConfig().apply {
        jdbcUrl = dbConfig.connectionString()
        driverClassName = "org.postgresql.Driver"
        username = dbConfig.user
        password = dbConfig.password
        minimumIdle = 0
        idleTimeout = dbConfig.idleTimeoutMs
    })
    val database = Database.connect(dataSource)
}

@JvmInline
value class ProjectName(val name: String) {
    override fun toString(): String {
        return name
    }
}
