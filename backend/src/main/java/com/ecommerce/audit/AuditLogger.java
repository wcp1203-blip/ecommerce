package com.ecommerce.audit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 寫稽核紀錄（#136）。後台修改商品、訂單狀態、退貨審核、退款都要呼叫。
 *
 * <p>
 * {@code MANDATORY}：一定要和原本的修改在同一個 transaction。修改成功紀錄才會存；
 * 紀錄存不進去，修改也會 rollback，不會有「改了卻沒有紀錄」的情況。
 *
 * <p>
 * before、after 傳 record 或 Map，會轉成 JSON 存起來。<b>不要放密碼、token、完整個資</b>；
 * 下面 {@link #SENSITIVE} 列的欄位名稱就算不小心傳進來也會被拿掉。
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class AuditLogger {

	/** 系統自動做的事（例如逾時取消）沒有操作者 */
	public static final Long SYSTEM = null;

	/** 這些欄位一律不存（比對時忽略大小寫） */
	private static final Set<String> SENSITIVE = Set.of("password", "passwordhash", "token", "secret", "hashkey",
			"hashiv", "recipientphone", "phone", "carriernum", "customeridentifier", "taxid");

	private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
	};

	private final AuditLogRepository logs;

	private final JsonMapper json;

	AuditLogger(AuditLogRepository logs, JsonMapper json) {
		this.logs = logs;
		this.json = json;
	}

	/**
	 * @param actorId 操作者 users.id；系統自動做的傳 {@link #SYSTEM}
	 * @param action 做了什麼，例如 {@code PRODUCT_UPDATED}
	 * @param targetType 對象種類，例如 {@code PRODUCT}
	 * @param targetId 對象 id 或編號
	 * @param before 改之前（新增時傳 null）
	 * @param after 改之後（刪除時傳 null）
	 */
	public void record(Long actorId, String action, String targetType, Object targetId, Object before, Object after) {
		logs.save(new AuditLog(actorId, action, targetType, String.valueOf(targetId), toMap(before), toMap(after)));
	}

	/** 某個對象的紀錄，新的在前 */
	@Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
	public List<AuditLog> history(String targetType, Object targetId) {
		return logs.findByTargetTypeAndTargetIdOrderByIdDesc(targetType, String.valueOf(targetId));
	}

	private Map<String, Object> toMap(Object value) {
		if (value == null) {
			return null;
		}
		Map<String, Object> map = json.convertValue(value, MAP);
		return redact(map);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> redact(Map<String, Object> map) {
		Map<String, Object> result = new LinkedHashMap<>();
		map.forEach((key, value) -> {
			if (SENSITIVE.contains(key.toLowerCase())) {
				return;
			}
			if (value instanceof Map<?, ?> nested) {
				result.put(key, redact((Map<String, Object>) nested));
			}
			else if (value instanceof List<?> list) {
				result.put(key, list.stream()
					.map(item -> item instanceof Map<?, ?> m ? redact((Map<String, Object>) m) : item)
					.toList());
			}
			else {
				result.put(key, value);
			}
		});
		return result;
	}

}
