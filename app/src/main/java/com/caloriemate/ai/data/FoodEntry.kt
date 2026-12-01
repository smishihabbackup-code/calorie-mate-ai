package com.caloriemate.ai.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "food_entries")
data class FoodEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val foodName: String,
    val mealType: String,
    val quantity: String,
    val calories: Int,
    val protein: Double,
    val carbs: Double,
    val fat: Double,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
