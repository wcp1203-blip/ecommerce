package com.ecommerce.audit;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 一筆稽核紀錄：誰、什麼時候、對什麼、做了什麼、改前改後（#136）。對應 audit_logs 資料表。
 *
 * <p>
 * {@code @Immutable}：Hibernate 不會對這個 entity 發 UPDATE。資料庫也有 trigger 擋 UPDATE、DELETE。
 */
@Entity
@Immutable
@Table(name = "audit_logs")
public class AuditLog {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "actor_id", updatable = false)
	private Long actorId;

	@Column(updatable = false)
	private String action;

	@Column(name = "target_type", updatable = false)
	private String targetType;

	@Column(name = "target_id", updatable = false)
	private String targetId;

	/** jsonb 欄位：Hibernate 把 Map 轉成 JSON 存進去（和 payments.raw_notification 一樣） */
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(updatable = false)
	private Map<String, Object> before;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(updatable = false)
	private Map<String, Object> after;

	@Column(name = "created_at", updatable = false)
	private Instant createdAt;

	protected AuditLog() {
	}

	AuditLog(Long actorId, String action, String targetType, String targetId, Map<String, Object> before,
			Map<String, Object> after) {
		this.actorId = actorId;
		this.action = action;
		this.targetType = targetType;
		this.targetId = targetId;
		this.before = before;
		this.after = after;
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	public Long getId() {
		return id;
	}

	public Long getActorId() {
		return actorId;
	}

	public String getAction() {
		return action;
	}

	public String getTargetType() {
		return targetType;
	}

	public String getTargetId() {
		return targetId;
	}

	public Map<String, Object> getBefore() {
		return before;
	}

	public Map<String, Object> getAfter() {
		return after;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
