package io.kotest.provided

import io.kotest.core.config.AbstractProjectConfig
import io.kotest.property.PropertyTesting

/**
 * Configuracion de Kotest para todo el proyecto (Kotest 6 la busca con este nombre exacto).
 * Minimo 100 iteraciones en los tests de propiedades.
 */
class ProjectConfig : AbstractProjectConfig() {
    override suspend fun beforeProject() {
        PropertyTesting.defaultIterationCount = 100
    }
}
