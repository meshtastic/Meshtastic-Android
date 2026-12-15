package org.meshtastic.tools.appfunctions

import androidx.appfunctions.compiler.core.AnnotatedAppFunctionSerializableProxy.ResolvedAnnotatedSerializableProxies
import androidx.appfunctions.compiler.core.AppFunctionLegacySchemaXmlGenerator
import androidx.appfunctions.compiler.core.AppFunctionSymbolResolver
import androidx.appfunctions.compiler.core.ProcessingException
import androidx.appfunctions.compiler.core.SymbolNotReadyException
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated

/**
 * Emits only the `<service>-v1.xml` asset, which androidx's own processor writes when `appfunctions:generateV1Xml=true`.
 * The Toolchain joins processorOptions with `File.pathSeparator`, so that option (its key has a ':') cannot be passed;
 * this runs the same generator the option guards, next to the unmodified androidx processor.
 */
class AppFunctionsV1Provider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        AppFunctionsV1Processor(environment)
}

private class AppFunctionsV1Processor(environment: SymbolProcessorEnvironment) : SymbolProcessor {
    private val generator = AppFunctionLegacySchemaXmlGenerator(environment.codeGenerator, environment.logger)
    private val logger: KSPLogger = environment.logger
    private var isProcessed = false

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (isProcessed) return emptyList()
        return try {
            val symbols = AppFunctionSymbolResolver(resolver)
            val entryPoints = symbols.resolveUnvalidatedAnnotatedAppFunctionServiceEntryPoints()
            try {
                entryPoints.forEach { it.validate() }
            } catch (e: SymbolNotReadyException) {
                return entryPoints.flatMap { it.getAllAnnotated() }
            }
            isProcessed = true
            val proxies = ResolvedAnnotatedSerializableProxies(symbols.resolveAllAnnotatedSerializableProxiesFromModule())
            entryPoints.forEach { generator.generateLegacyIndexXml(it, proxies) }
            emptyList()
        } catch (e: ProcessingException) {
            logger.error(e.message.orEmpty(), e.symbol)
            emptyList()
        }
    }
}
