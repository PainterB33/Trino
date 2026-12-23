package io.github.PainterB33.trino.data.sync

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.PainterB33.trino.core.Discovery
import io.github.PainterB33.trino.core.ListeningOrigin
import io.github.PainterB33.trino.core.ListeningOutcome
import io.github.PainterB33.trino.core.ListeningRecord
import io.github.PainterB33.trino.core.SyncState
import kotlinx.coroutines.tasks.await
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Firestore implementation of [CloudStore]. Documents mirror the local
 * rows one-to-one under `users/{uid}/listenings/{id}` and
 * `users/{uid}/discoveries/{speciesCode}`; timestamps travel as
 * Firestore `timestamp` and enum fields as their [name]. Fields the
 * rules require but that may be null (`speciesCode`, `confidence`) are
 * written as explicit nulls; optional fields (`lat`, `lon`,
 * `inferenceMs`) are omitted when null because the rules reject a
 * present-but-null optional key.
 *
 * The whole class is inert when the build has no Firebase
 * configuration (no google-services.json): every call then throws
 * [IllegalStateException], which callers treat as not-configured.
 */
@Singleton
class FirestoreCloudStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : CloudStore {
        private val appContext = context.applicationContext

        private val firestore: FirebaseFirestore? by lazy {
            FirebaseApp.getApps(appContext).firstOrNull()?.let { FirebaseFirestore.getInstance(it) }
        }

        private fun db(): FirebaseFirestore = checkNotNull(firestore) { "Firebase is not configured in this build" }

        override suspend fun uploadListening(
            ownerId: String,
            record: ListeningRecord,
        ) {
            db()
                .collection(USERS)
                .document(ownerId)
                .collection(LISTENINGS)
                .document(record.id)
                .set(record.toRemoteFields())
                .await()
        }

        override suspend fun uploadDiscovery(
            ownerId: String,
            discovery: Discovery,
        ) {
            db()
                .collection(USERS)
                .document(ownerId)
                .collection(DISCOVERIES)
                .document(discovery.speciesCode)
                .set(discovery.toRemoteFields())
                .await()
        }

        override suspend fun downloadListenings(ownerId: String): List<ListeningRecord> =
            db()
                .collection(USERS)
                .document(ownerId)
                .collection(LISTENINGS)
                .get()
                .await()
                .documents
                .mapNotNull { it.toListeningRecord() }

        override suspend fun downloadDiscoveries(ownerId: String): List<Discovery> =
            db()
                .collection(USERS)
                .document(ownerId)
                .collection(DISCOVERIES)
                .get()
                .await()
                .documents
                .mapNotNull { it.toDiscovery() }

        private fun ListeningRecord.toRemoteFields(): Map<String, Any?> {
            val fields =
                mutableMapOf<String, Any?>(
                    "id" to id,
                    "ownerId" to ownerId,
                    "outcome" to outcome.name,
                    "speciesCode" to speciesCode,
                    "timestamp" to Timestamp(Date.from(timestamp)),
                    "confidence" to confidence,
                    "origin" to origin.name,
                    "modelVersion" to modelVersion,
                    "durationMs" to durationMs,
                    "deleted" to deleted,
                    "updatedAt" to Timestamp(Date.from(updatedAt)),
                    "syncState" to SyncState.SYNCED.name,
                )
            lat?.let { fields["lat"] = it }
            lon?.let { fields["lon"] = it }
            inferenceMs?.let { fields["inferenceMs"] = it }
            return fields
        }

        private fun Discovery.toRemoteFields(): Map<String, Any> =
            mapOf(
                "ownerId" to ownerId,
                "speciesCode" to speciesCode,
                "discoveredAt" to Timestamp(Date.from(discoveredAt)),
                "listeningId" to listeningId,
                "updatedAt" to Timestamp(Date.from(updatedAt)),
                "syncState" to SyncState.SYNCED.name,
            )

        private fun DocumentSnapshot.toListeningRecord(): ListeningRecord? {
            val data = data ?: return null
            return ListeningRecord(
                id = id,
                ownerId = data["ownerId"] as String,
                outcome = ListeningOutcome.valueOf(data["outcome"] as String),
                speciesCode = data["speciesCode"] as? String,
                confidence = (data["confidence"] as? Number)?.toDouble(),
                origin = ListeningOrigin.valueOf(data["origin"] as String),
                timestamp = (data["timestamp"] as Timestamp).toDate().toInstant(),
                modelVersion = data["modelVersion"] as String,
                durationMs = (data["durationMs"] as Number).toLong(),
                lat = (data["lat"] as? Number)?.toDouble(),
                lon = (data["lon"] as? Number)?.toDouble(),
                deleted = data["deleted"] as Boolean,
                updatedAt = (data["updatedAt"] as Timestamp).toDate().toInstant(),
                syncState = SyncState.SYNCED,
                inferenceMs = (data["inferenceMs"] as? Number)?.toDouble(),
            )
        }

        private fun DocumentSnapshot.toDiscovery(): Discovery? {
            val data = data ?: return null
            return Discovery(
                ownerId = data["ownerId"] as String,
                speciesCode = id,
                discoveredAt = (data["discoveredAt"] as Timestamp).toDate().toInstant(),
                listeningId = data["listeningId"] as String,
                updatedAt = (data["updatedAt"] as Timestamp).toDate().toInstant(),
                syncState = SyncState.SYNCED,
            )
        }

        private companion object {
            const val USERS = "users"
            const val LISTENINGS = "listenings"
            const val DISCOVERIES = "discoveries"
        }
    }
