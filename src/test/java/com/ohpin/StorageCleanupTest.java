package com.ohpin;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ohpin.material.service.StorageCleanupService;
import com.ohpin.shared.api.ApiFailure;
import com.ohpin.shared.infrastructure.SupabaseGateway;
import com.ohpin.shared.security.Caller;
import java.util.*;
import org.junit.jupiter.api.Test;

class StorageCleanupTest {
  private final SupabaseGateway db = mock(SupabaseGateway.class);
  private final Caller owner = new Caller(UUID.randomUUID(), "token", true, null);
  private final ObjectMapper json = new ObjectMapper();
  private final String path = owner.id() + "/upload/source.pdf";

  private void pending() {
    when(db.rpc(eq(owner), eq("ohpin_storage_orphans"), any())).thenReturn(json.createArrayNode());
    when(db.get(eq(owner), eq("storage_cleanup_jobs"), anyMap()))
        .thenReturn(
            json.valueToTree(
                List.of(
                    Map.of(
                        "id",
                        UUID.randomUUID().toString(),
                        "bucket",
                        "course-materials",
                        "object_path",
                        path))));
  }

  @Test
  void referencedSourceIsNeverRemoved() {
    pending();
    when(db.get(eq(owner), eq("material_versions"), anyMap()))
        .thenReturn(json.valueToTree(List.of(Map.of("id", "still-used"))));
    assertThat(new StorageCleanupService(db).retry(owner)).isFalse();
    verify(db, never()).removeObjects(any(), anyString(), anyList());
    verify(db, never()).delete(any(), anyString(), anyMap());
  }

  @Test
  void storageFailureRetainsJobForRetry() {
    pending();
    when(db.get(eq(owner), eq("material_versions"), anyMap())).thenReturn(json.createArrayNode());
    doThrow(new ApiFailure(502, "unavailable"))
        .when(db)
        .removeObjects(any(), anyString(), anyList());
    assertThat(new StorageCleanupService(db).retry(owner)).isFalse();
    verify(db, never()).delete(any(), anyString(), anyMap());
  }

  @Test
  void orphanSweepRemovesReturnedObjectsPerBucketAndNeverFailsTheDelete() {
    when(db.get(eq(owner), eq("storage_cleanup_jobs"), anyMap())).thenReturn(json.createArrayNode());
    var slides = new ArrayList<Map<String, String>>();
    for (int i = 0; i < 150; i++)
      slides.add(Map.of("bucket", "lecture-slides", "object_path", owner.id() + "/u/" + i + ".jpg"));
    var rows = new ArrayList<Map<String, String>>(slides);
    rows.add(Map.of("bucket", "course-materials", "object_path", path));
    when(db.rpc(eq(owner), eq("ohpin_storage_orphans"), any())).thenReturn(json.valueToTree(rows));

    assertThat(new StorageCleanupService(db).retry(owner)).isTrue();
    verify(db, times(2)).removeObjects(eq(owner), eq("lecture-slides"), anyList());
    verify(db).removeObjects(owner, "course-materials", List.of(path));

    doThrow(new ApiFailure(404, "function missing")).when(db).rpc(any(), anyString(), any());
    assertThat(new StorageCleanupService(db).retry(owner)).isTrue();
  }

  @Test
  void successfulCleanupRemovesJobOnlyAfterObject() {
    pending();
    when(db.get(eq(owner), eq("material_versions"), anyMap())).thenReturn(json.createArrayNode());
    assertThat(new StorageCleanupService(db).retry(owner)).isTrue();
    var order = inOrder(db);
    order.verify(db).removeObjects(owner, "course-materials", List.of(path));
    order.verify(db).delete(eq(owner), eq("storage_cleanup_jobs"), anyMap());
  }
}
