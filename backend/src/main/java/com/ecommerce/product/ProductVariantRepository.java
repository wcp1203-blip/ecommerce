package com.ecommerce.product;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ProductVariantRepository extends JpaRepository<ProductVariant, Long> {

	/** 方法名稱產生查詢：SELECT ... WHERE sku = ? 有沒有資料 */
	boolean existsBySku(String sku);

	/**
	 * 扣庫存（#20）：只有規格啟用中、而且庫存夠的時候才扣。回傳 1 = 扣成功，0 = 庫存不夠或已停用。
	 *
	 * <p>
	 * 「檢查夠不夠」和「扣掉」寫在同一個 UPDATE 的 WHERE 裡，資料庫一次做完，中間不會被別人插隊。
	 * 兩個人同時買最後一件時，資料庫會讓第二個 UPDATE 等第一個做完，再重新檢查 {@code stock >= :quantity}，
	 * 這時已經是 0，所以第二個回 0，不會變成 -1。（資料表的 CHECK (stock >= 0) 是最後一道防線）
	 *
	 * <p>
	 * version 也加 1：後台剛好在改這個規格時，後台的樂觀鎖會發現資料變了，回 VERSION_CONFLICT，不會用舊庫存蓋掉。
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			UPDATE ProductVariant v
			SET v.stock = v.stock - :quantity, v.version = v.version + 1, v.updatedAt = :now
			WHERE v.id = :id AND v.active = true AND v.stock >= :quantity
			""")
	int decreaseStock(@Param("id") long id, @Param("quantity") int quantity, @Param("now") Instant now);

	/** 回補庫存（取消訂單）。規格停用了也要補回去，之後重新啟用時庫存才是對的 */
	@Modifying(flushAutomatically = true)
	@Query("""
			UPDATE ProductVariant v
			SET v.stock = v.stock + :quantity, v.version = v.version + 1, v.updatedAt = :now
			WHERE v.id = :id
			""")
	int increaseStock(@Param("id") long id, @Param("quantity") int quantity, @Param("now") Instant now);

}
