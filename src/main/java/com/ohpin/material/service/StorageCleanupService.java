package com.ohpin.material.service;

import com.ohpin.material.entity.SourcePath;
import com.ohpin.shared.api.ApiFailure;
import com.ohpin.shared.infrastructure.SupabaseGateway;
import com.ohpin.shared.security.Caller;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class StorageCleanupService {
  private final SupabaseGateway db;

  public StorageCleanupService(SupabaseGateway db) {
    this.db = db;
  }

  public boolean retry(Caller c) {
    boolean complete;
    try {
      complete = processPending(c);
    } catch (ApiFailure e) {
      complete = false;
    }
    sweepOrphans(c);
    return complete;
  }

  /**
   * Upload happens before the material is saved, so a cancelled or closed conversion leaves files no row points to.
   * The DB function returns the caller's day-old ones. Best effort: a failure here must not report the delete as pending.
   */
  private void sweepOrphans(Caller c) {
    try {
      var byBucket = new HashMap<String, List<String>>();
      for (var row : db.rpc(c, "ohpin_storage_orphans", Map.of()))
        byBucket
            .computeIfAbsent(row.path("bucket").asText(), b -> new ArrayList<>())
            .add(row.path("object_path").asText());
      for (var e : byBucket.entrySet()) {
        var paths = e.getValue();
        for (int i = 0; i < paths.size(); i += 100)
          db.removeObjects(c, e.getKey(), paths.subList(i, Math.min(i + 100, paths.size())));
      }
    } catch (ApiFailure e) {
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn("Storage orphan sweep skipped; status={}", e.status());
    }
  }

  private boolean processPending(Caller c) {
    boolean complete = true;
    var jobs =
        db.get(
            c,
            "storage_cleanup_jobs",
            Map.of(
                "select",
                "id,bucket,object_path",
                "owner_id",
                "eq." + c.id(),
                "order",
                "created_at.asc",
                "limit",
                "100"));
    for (var job : jobs) {
      try {
        String path = SourcePath.owned(c.id(), job.path("object_path").asText());
        String bucket = job.path("bucket").asText();
        // A source may still be used by another version; never delete referenced objects.
        String table = bucket.equals("course-materials") ? "material_versions" : "slides";
        String column = bucket.equals("course-materials") ? "source_path" : "image_path";
        if (!db.get(c, table, Map.of("select", "id", column, "eq." + path, "limit", "1"))
            .isEmpty()) {
          complete = false;
          continue;
        }
        db.removeObjects(c, bucket, List.of(path));
        db.delete(
            c,
            "storage_cleanup_jobs",
            Map.of("id", "eq." + job.path("id").asText(), "select", "id"));
      } catch (ApiFailure e) {
        complete = false;
        org.slf4j.LoggerFactory.getLogger(getClass())
            .warn("Storage cleanup retained for retry; status={}", e.status());
      }
    }
    return complete && jobs.size() < 100;
  }
}
