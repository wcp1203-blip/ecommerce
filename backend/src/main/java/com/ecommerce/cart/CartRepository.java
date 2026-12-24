package com.ecommerce.cart;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 購物車的資料存取，也包含購物車需要的商品查詢（JOIN 商品、規格、圖片）。 */
interface CartRepository extends JpaRepository<Cart, Long> {

	/**
	 * 會員還沒有購物車就建一台，已經有就什麼都不做。
	 *
	 * <p>
	 * 用 PostgreSQL 的 {@code ON CONFLICT DO NOTHING}：兩個請求同時進來時，「先查有沒有、沒有再 INSERT」
	 * 會兩邊都查到沒有、都去 INSERT，後到的撞 UNIQUE 變成 500。交給資料庫在同一個指令裡判斷就不會。
	 */
	@Modifying
	@Query(value = "INSERT INTO carts (user_id) VALUES (:userId) ON CONFLICT (user_id) DO NOTHING", nativeQuery = true)
	void createIfMissing(@Param("userId") long userId);

	/** 只讀用（GET /cart），不鎖 */
	Optional<Cart> findByUserId(long userId);

	/**
	 * 要修改購物車時用：{@code SELECT ... FOR UPDATE}，把這台購物車鎖到交易結束。
	 *
	 * <p>
	 * 同一個會員開兩個分頁同時按「加入購物車」時，後到的請求會在這裡等前一個做完，
	 * 讀到的是加完之後的數量，不會兩邊都讀到舊數量、各加各的，結果少算一次。
	 * 鎖的只有這個會員的購物車，其他會員不受影響。
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT c FROM Cart c WHERE c.userId = :userId")
	Optional<Cart> lockByUserId(@Param("userId") long userId);

	/** 要加入的規格目前狀態。找不到規格時回 empty */
	@Query("""
			SELECT new com.ecommerce.cart.VariantState(v.id, v.stock, v.active, p.status)
			FROM ProductVariant v JOIN v.product p
			WHERE v.id IN :variantIds
			""")
	List<VariantState> findVariantStates(@Param("variantIds") Collection<Long> variantIds);

	/**
	 * 購物車畫面要的每一列：品項 JOIN 規格 JOIN 商品，價格、庫存都是現在的值。
	 * 依加入順序排列（同時加入的用 id 排，順序固定）。
	 */
	@Query("""
			SELECT new com.ecommerce.cart.CartLineRow(
			    v.id, p.id, p.slug, p.name, v.name, v.sku, v.price, i.quantity, v.stock, v.active, p.status)
			FROM CartItem i
			JOIN ProductVariant v ON v.id = i.variantId
			JOIN v.product p
			WHERE i.cartId = :cartId
			ORDER BY i.id
			""")
	List<CartLineRow> findLines(@Param("cartId") long cartId);

	/** 每個商品的所有圖片，依顯示順序。第一張就是封面（同 ProductImageRepository.findCovers） */
	@Query("""
			SELECT new com.ecommerce.cart.ProductCover(i.product.id, i.url)
			FROM ProductImage i
			WHERE i.product.id IN :productIds
			ORDER BY i.sortOrder, i.id
			""")
	List<ProductCover> findImagesInOrder(@Param("productIds") Collection<Long> productIds);

}
