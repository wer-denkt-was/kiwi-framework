package de.kiwi.testing.duplicates

import de.kiwi.api.domain.UserDescriptor
import de.kiwi.api.olap.AnalyticalReportQuery
import de.kiwi.framework.infrastructure.generic.Publisher
import de.kiwi.framework.infrastructure.generic.Publisher_

// Two report queries for the same entity type, see SpringAnalyticalReportProviderTest

class FirstPublisherReport : AnalyticalReportQuery<Publisher>() {
    override val root = Publisher_.class_!!
    override val fields by defineFields { metric("total", count()) }
    override fun preAuthorize(user: UserDescriptor) {}
}

class SecondPublisherReport : AnalyticalReportQuery<Publisher>() {
    override val root = Publisher_.class_!!
    override val fields by defineFields { metric("total", count()) }
    override fun preAuthorize(user: UserDescriptor) {}
}
