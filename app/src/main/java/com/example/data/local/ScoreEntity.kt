package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "scores")
data class ScoreEntity(
    @PrimaryKey val id: String,
    val title: String,
    val composer: String,
    val genre: String,
    val difficulty: String,
    val keyLabel: String,
    val timeLabel: String,
    val tempoBpm: Int,
    val measureCount: Int,
    val sourceFormat: String, // MUSIC_XML, MIDI, PDF_REFERENCE, IMAGE_REFERENCE
    val storageType: String,  // ASSET, FILE
    val storagePath: String,  // asset path or absolute internal file path
    val isFavorite: Boolean = false,
    val isPersonal: Boolean = false,
    val isPublicDomain: Boolean = true,
    val lastOpenedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)
