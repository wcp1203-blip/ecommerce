package com.ecommerce.audit;

import java.util.List;

import org.springframework.data.repository.Repository;

/**
 * 只繼承最基本的 {@code Repository}，不是 JpaRepository：這樣就只有下面寫出來的方法，
 * 沒有 delete、deleteAll 可以用（紀錄只能新增）。
 */
interface AuditLogRepository extends Repository<AuditLog, Long> {

	AuditLog save(AuditLog log);

	/** 某個對象的紀錄，新的在前（測試和之後的後台查詢用） */
	List<AuditLog> findByTargetTypeAndTargetIdOrderByIdDesc(String targetType, String targetId);

}
