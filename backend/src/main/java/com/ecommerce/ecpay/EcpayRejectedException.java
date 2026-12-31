package com.ecommerce.ecpay;

import com.ecommerce.common.error.ApiException;
import com.ecommerce.common.error.ErrorCode;

/**
 * 綠界有收到請求，但拒絕處理（RtnCode 不是 1），例如字軌用完、載具格式不對。
 * 和「連不上綠界」分開，因為馬上重試通常沒有用。沒有特別處理時和其他綠界錯誤一樣回 502。
 */
public class EcpayRejectedException extends ApiException {

	private final int rtnCode;

	private final String rtnMsg;

	public EcpayRejectedException(int rtnCode, String rtnMsg) {
		super(ErrorCode.ECPAY_ERROR, "電子發票服務暫時無法使用");
		this.rtnCode = rtnCode;
		this.rtnMsg = rtnMsg;
	}

	public int getRtnCode() {
		return this.rtnCode;
	}

	/** 綠界的錯誤訊息，寫 log 用，不要回給客人 */
	public String getRtnMsg() {
		return this.rtnMsg;
	}

}
