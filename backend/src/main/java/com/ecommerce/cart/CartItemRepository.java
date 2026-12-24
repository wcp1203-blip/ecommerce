package com.ecommerce.cart;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface CartItemRepository extends JpaRepository<CartItem, Long> {

	Optional<CartItem> findByCartIdAndVariantId(Long cartId, Long variantId);

	List<CartItem> findByCartId(Long cartId);

	/** 直接下 DELETE，不用先查出來。回傳刪掉幾筆 */
	@Modifying
	@Query("DELETE FROM CartItem i WHERE i.cartId = :cartId AND i.variantId = :variantId")
	int deleteItem(@Param("cartId") Long cartId, @Param("variantId") Long variantId);

	/** 清空購物車（下單成功後） */
	@Modifying
	@Query("DELETE FROM CartItem i WHERE i.cartId = :cartId")
	int deleteAllInCart(@Param("cartId") Long cartId);

}
