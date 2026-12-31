package com.ecommerce.order;

/** 物流狀態，對應 shipments.status 的 CHECK 限制 */
public enum ShipmentStatus {

	/** 還沒建立物流單（#76） */
	PENDING(0),
	/** 建好物流單，等寄貨 */
	CREATED(1),
	SHIPPED(2),
	ARRIVED(3),
	/** 已取貨、逾期未取都是最後一步，不會互相轉換 */
	PICKED_UP(4),
	RETURNED(4);

	private final int step;

	ShipmentStatus(int step) {
		this.step = step;
	}

	/** 走到第幾步，數字大的比較後面 */
	int step() {
		return step;
	}

}
