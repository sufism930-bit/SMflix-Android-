package com.smflix.android.domain.repository

import com.smflix.android.domain.model.CatalogTitle
import com.smflix.android.domain.model.MediaType
import kotlinx.coroutines.flow.Flow

/**
 * Domain-facing catalogue contract. Implementations decide whether data comes
 * from cache, remote metadata services, or installed add-ons.
 */
interface CatalogRepository {
    fun observeTitles(mediaType: MediaType): Flow<List<CatalogTitle>>

    suspend fun refresh(mediaType: MediaType): Result<Int>

    suspend fun search(query: String, mediaType: MediaType? = null): Result<List<CatalogTitle>>
}
