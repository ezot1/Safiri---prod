package com.example

import com.example.storage.StudentPhotoEncoder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudentPhotoEncoderTest {

    @Test
    fun isValidFirestorePhotoValue_acceptsHttpsAndBoundedJpegDataUri() {
        assertTrue(
            StudentPhotoEncoder.isValidFirestorePhotoValue(
                "https://example.supabase.co/storage/v1/object/public/safiri-storage/students/st_1.jpg"
            )
        )
        assertTrue(
            StudentPhotoEncoder.isValidFirestorePhotoValue(
                "data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAA=="
            )
        )
    }

    @Test
    fun isValidFirestorePhotoValue_rejectsUnsafeOrOversizedValues() {
        assertFalse(StudentPhotoEncoder.isValidFirestorePhotoValue(null))
        assertFalse(StudentPhotoEncoder.isValidFirestorePhotoValue(""))
        assertFalse(StudentPhotoEncoder.isValidFirestorePhotoValue("   "))
        assertFalse(StudentPhotoEncoder.isValidFirestorePhotoValue("http://insecure.example/photo.jpg"))
        assertFalse(StudentPhotoEncoder.isValidFirestorePhotoValue("content://media/external/images/1"))
        assertFalse(StudentPhotoEncoder.isValidFirestorePhotoValue("javascript:alert(1)"))
        assertFalse(
            StudentPhotoEncoder.isValidFirestorePhotoValue(
                "data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg=="
            )
        )
        assertFalse(
            StudentPhotoEncoder.isValidFirestorePhotoValue(
                "data:image/jpeg;base64," + "A".repeat(160_000)
            )
        )
    }
}
