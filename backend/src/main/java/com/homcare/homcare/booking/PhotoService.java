package com.homcare.homcare.booking;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.homcare.homcare.account.AccountService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class PhotoService {
    private static final int MAX_SIZE = 5 * 1024 * 1024;
    private static final long TEMP_AGE = Duration.ofHours(24).toMillis();
    enum Kind { CUSTOMER_REQUEST, BEFORE, AFTER, COMPLAINT }
    record Photo(String id, Kind kind, String ownerName, long createdMs, boolean mine) {}
    record Image(String type, byte[] data) {}
    private record Ref(String booking, String owner, Kind kind, long createdMs) {}

    private final BookingStore store;
    private final JdbcClient db;

    PhotoService(BookingStore store, JdbcClient db) {
        this.store = store;
        this.db = db;
    }

    private static ResponseStatusException invalid(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }

    // Validate the decoded format and dimensions, and discard metadata and trailing non-image content.
    static Image decode(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_SIZE) throw invalid("Mỗi ảnh tối đa 5 MB.");
        try (var input = file.getInputStream(); var stream = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalid("Tệp không phải ảnh JPEG hoặc PNG hợp lệ.");
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png")) throw invalid("Chỉ nhận JPEG hoặc PNG.");
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 10000 || height > 10000 || (long) width * height > 16_000_000) {
                    throw invalid("Ảnh tối đa 16 triệu điểm ảnh và 10.000 điểm mỗi chiều.");
                }
                var bytes = new ByteArrayOutputStream();
                try (var output = new MemoryCacheImageOutputStream(bytes)) {
                    if (!ImageIO.write(reader.read(0), format, output)) throw invalid("Không đọc được ảnh.");
                }
                if (bytes.size() > MAX_SIZE) throw invalid("Ảnh sau xử lý vượt quá 5 MB.");
                return new Image("image/" + format, bytes.toByteArray());
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid("Ảnh bị lỗi. Hãy chọn một ảnh JPEG hoặc PNG khác.");
        }
    }

    @Transactional
    public Photo save(Actor actor, String booking, Kind kind, UUID requestId, Image image) {
        if (booking != null) {
            var b = store.lockCurrent(booking, row -> row.assignedTo(actor.id()));
            if (kind != Kind.BEFORE && kind != Kind.AFTER) throw invalid("Loại ảnh không hợp lệ.");
            if ((kind == Kind.BEFORE && b.status() != BookingStatus.CONFIRMED)
                    || (kind == Kind.AFTER && b.status() != BookingStatus.IN_PROGRESS)) {
                throw BookingStore.conflict("PHOTO_STAGE", "Trạng thái đơn không phù hợp để nộp loại ảnh này.");
            }
        } else {
            db.sql("UPDATE hc_accounts SET session_version=session_version WHERE id=?").param(actor.id()).update();
        }
        String key = requestId == null ? UUID.randomUUID().toString() : requestId.toString();
        var previous = db.sql("""
                SELECT id,booking_id,kind FROM hc_booking_attachments WHERE owner_id=? AND request_id=?
                """).params(actor.id(), key).query((rs, row) -> {
            if (!java.util.Objects.equals(rs.getString(2), booking) || !kind.name().equals(rs.getString(3))) {
                throw BookingStore.conflict("PHOTO_REUSED", "Ảnh này đã được sử dụng.");
            }
            return rs.getString(1);
        }).optional();
        if (previous.isPresent()) return find(previous.get(), actor.id());
        if (booking == null) {
            int count = db.sql("""
                    SELECT COUNT(*) FROM hc_booking_attachments WHERE owner_id=? AND booking_id IS NULL AND created_ms>?
                    """).params(actor.id(), System.currentTimeMillis() - TEMP_AGE).query(Integer.class).single();
            if (count >= 20) throw invalid("Đã có 20 ảnh tạm. Hãy bỏ bớt ảnh chưa sử dụng.");
        } else if (db.sql("SELECT COUNT(*) FROM hc_booking_attachments WHERE booking_id=? AND kind=? AND owner_id=?")
                .params(booking, kind.name(), actor.id()).query(Integer.class).single() >= 5) {
            throw invalid("Mỗi nhóm tối đa 5 ảnh.");
        }
        String id = UUID.randomUUID().toString();
        db.sql("""
                INSERT INTO hc_booking_attachments(id,booking_id,owner_id,request_id,kind,media_type,created_ms,image_data)
                VALUES (:id,:booking,:owner,:key,:kind,:type,:now,:data)
                """).param("id", id).param("booking", booking, java.sql.Types.VARCHAR).param("owner", actor.id())
                .param("key", key).param("kind", kind.name()).param("type", image.type())
                .param("now", System.currentTimeMillis()).param("data", image.data(), java.sql.Types.VARBINARY).update();
        return find(id, actor.id());
    }

    void attach(String owner, List<UUID> ids, String booking, String complaint) {
        if (ids == null || ids.isEmpty()) return;
        if (ids.size() > 5 || new HashSet<>(ids).size() != ids.size()) throw invalid("Chọn tối đa 5 ảnh khác nhau.");
        for (UUID id : ids.stream().sorted().toList()) {
            int updated = db.sql("""
                    UPDATE hc_booking_attachments SET booking_id=:booking, complaint_id=:complaint, kind=:kind
                    WHERE id=:id AND owner_id=:owner AND booking_id IS NULL AND created_ms>:cutoff
                    """).param("booking", booking).param("complaint", complaint, java.sql.Types.VARCHAR)
                    .param("kind", complaint == null ? "CUSTOMER_REQUEST" : "COMPLAINT")
                    .param("id", id.toString()).param("owner", owner)
                    .param("cutoff", System.currentTimeMillis() - TEMP_AGE).update();
            if (updated != 1) throw BookingStore.conflict("INVALID_ATTACHMENT", "Ảnh không khả dụng hoặc đã hết hạn.");
        }
    }

    private static final String SELECT = """
            SELECT f.id,f.kind,a.full_name,f.created_ms,f.owner_id FROM hc_booking_attachments f
            JOIN hc_accounts a ON a.id=f.owner_id
            """;

    private static org.springframework.jdbc.core.RowMapper<Photo> mapper(String viewer) {
        return (rs, i) -> new Photo(rs.getString(1), Kind.valueOf(rs.getString(2)), rs.getString(3),
                rs.getLong(4), rs.getString(5).equals(viewer));
    }

    private Photo find(String id, String viewer) {
        return db.sql(SELECT + " WHERE f.id=?").param(id).query(mapper(viewer)).single();
    }

    List<Photo> list(Actor actor, String booking) {
        var order = store.require(booking, actor::canView);
        if (actor.role() == AccountService.Role.TECHNICIAN && order.status() == BookingStatus.CANCELLED)
            throw BookingStore.notFound();
        return db.sql(SELECT + " WHERE f.booking_id=? AND f.complaint_id IS NULL ORDER BY f.created_ms")
                .param(booking).query(mapper(actor.id())).list();
    }

    List<Photo> evidence(String complaint) {
        return db.sql(SELECT + " WHERE f.complaint_id=? ORDER BY f.created_ms").param(complaint).query(mapper(null)).list();
    }

    @Transactional(readOnly = true)
    public Image read(Actor actor, String id) {
        var ref = db.sql("SELECT booking_id,owner_id,kind,created_ms FROM hc_booking_attachments WHERE id=?")
                .param(id).query((rs, i) -> new Ref(rs.getString(1), rs.getString(2),
                        Kind.valueOf(rs.getString(3)), rs.getLong(4))).optional().orElseThrow(BookingStore::notFound);
        if (ref.booking == null) {
            if (!actor.id().equals(ref.owner) || ref.createdMs <= System.currentTimeMillis() - TEMP_AGE)
                throw BookingStore.notFound();
        } else {
            var b = store.require(ref.booking, actor::canView);
            if (actor.role() == AccountService.Role.TECHNICIAN
                    && (ref.kind == Kind.COMPLAINT || b.status() == BookingStatus.CANCELLED)) throw BookingStore.notFound();
        }
        return db.sql("SELECT media_type,image_data FROM hc_booking_attachments WHERE id=?").param(id)
                .query((rs, i) -> new Image(rs.getString(1), rs.getBytes(2))).optional().orElseThrow(BookingStore::notFound);
    }

    void remove(String owner, String id) {
        if (db.sql("DELETE FROM hc_booking_attachments WHERE id=? AND owner_id=? AND booking_id IS NULL")
                .params(id, owner).update() == 0) throw BookingStore.notFound();
    }

    @Scheduled(fixedDelay = 3600000, initialDelay = 60000)
    public void purgeExpired() {
        db.sql("DELETE FROM hc_booking_attachments WHERE booking_id IS NULL AND created_ms<=?")
                .param(System.currentTimeMillis() - TEMP_AGE).update();
    }
}

@RestController
class PhotoController {
    private final PhotoService photos;
    PhotoController(PhotoService photos) { this.photos = photos; }

    @PostMapping(value = "/api/bookings/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PhotoService.Photo upload(@AuthenticationPrincipal AccountService.Login login, @RequestParam MultipartFile file,
                              @RequestParam(required = false) UUID requestId) {
        return photos.save(Actor.of(login), null, PhotoService.Kind.CUSTOMER_REQUEST, requestId, PhotoService.decode(file));
    }

    @DeleteMapping("/api/bookings/uploads/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void discard(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        photos.remove(login.accountId(), id.toString());
    }

    @PostMapping(value = "/api/technician/jobs/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PhotoService.Photo submit(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                              @RequestParam PhotoService.Kind kind, @RequestParam MultipartFile file,
                              @RequestParam(required = false) UUID requestId) {
        return photos.save(Actor.of(login), id.toString(), kind, requestId, PhotoService.decode(file));
    }

    @GetMapping({"/api/bookings/{id}/photos", "/api/technician/jobs/{id}/photos", "/api/admin/bookings/{id}/photos"})
    List<PhotoService.Photo> list(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return photos.list(Actor.of(login), id.toString());
    }

    @GetMapping("/api/account/attachments/{id}")
    ResponseEntity<byte[]> image(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        var image = photos.read(Actor.of(login), id.toString());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(image.type())).body(image.data());
    }
}
