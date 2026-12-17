/*************************************************************************************
 * Product: Adempiere ERP & CRM Smart Business Solution                              *
 * This program is free software; you can redistribute it and/or modify it           *
 * under the terms version 2 or later of the GNU General Public License as published *
 * by the Free Software Foundation. This program is distributed in the hope          *
 * that it will be useful, but WITHOUT ANY WARRANTY; without even the implied        *
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.                  *
 * See the GNU General Public License for more details.                              *
 * You should have received a copy of the GNU General Public License along           *
 * with this program; if not, write to the Free Software Foundation, Inc.,           *
 * 59 Temple Place, Suite 330, Boston, MA 02111-1307 USA.                            *
 * For the text or an alternative of this public license, you may reach us           *
 * Copyright (C) 2012-2018 E.R.P. Consultores y Asociados, S.A. All Rights Reserved. *
 * Contributor(s): Yamel Senih www.erpya.com                                         *
 *************************************************************************************/
package org.spin.pos.service.cash;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.util.Optional;

import org.adempiere.core.domains.models.I_C_ConversionType;
import org.adempiere.core.domains.models.I_C_Payment;
import org.adempiere.core.domains.models.I_C_PaymentMethod;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.*;
import org.compiere.util.*;
import org.spin.backend.grpc.pos.CreatePaymentRequest;
import org.spin.base.util.ConvertUtil;
import org.spin.pos.service.order.OrderManagement;
import org.spin.pos.service.order.OrderUtil;
import org.spin.pos.service.payment.GiftCardManagement;
import org.spin.pos.service.payment.InstallmentManagement;
import org.spin.pos.service.payment.PaymentManagement;
import org.spin.pos.service.pos.POS;
import org.spin.pos.util.ColumnsAdded;
import org.spin.service.grpc.util.value.NumberManager;
import org.spin.service.grpc.util.value.TimeManager;

/**
 * This class manage all related to collecting and payment methods
 * @author Yamel Senih, ysenih@erpya.com , http://www.erpya.com
 */
public class CollectingManagement {

	/**
	 * Create Payment based on request, transaction name and pos
	 * @param request
	 * @param pointOfSalesDefinition
	 * @param transactionName
	 * @return
	 */
	public static  MPayment createPaymentFromOrder(MOrder salesOrder, CreatePaymentRequest request, MPOS pointOfSalesDefinition, String transactionName) {
		OrderManagement.validateOrderReleased(salesOrder);
		OrderUtil.setCurrentDate(salesOrder);
		String tenderType = request.getTenderTypeCode();
		if (request.getAllocatePaymentId() <= 0) {
			throw new AdempiereException("@C_POSPaymentTypeAllocation_ID@ @IsMandatory@");
		}
		PO paymentTypeAllocation = POS.getPaymentTypeAllocation(request.getAllocatePaymentId(), null);
		if (paymentTypeAllocation == null || paymentTypeAllocation.get_ID() <= 0) {
			throw new AdempiereException("@C_POSPaymentTypeAllocation_ID@ @NotFound@");
		}
		if(Util.isEmpty(tenderType)) {
			tenderType = MPayment.TENDERTYPE_Cash;
		}
		if(tenderType.equals(MPayment.TENDERTYPE_CreditMemo) && request.getInvoiceId() <= 0 && paymentTypeAllocation.get_ValueAsBoolean(ColumnsAdded.IsMandatoryCreditMemoRef)) {
			throw new AdempiereException("@" + ColumnsAdded.COLUMNNAME_ECA14_Invoice_Reference_ID + "@ @IsMandatory@");
		}
		if(!OrderUtil.isValidOrder(salesOrder)) {
			throw new AdempiereException("@ActionNotAllowedHere@");
		}
		if(pointOfSalesDefinition.getC_BankAccount_ID() <= 0) {
			throw new AdempiereException("@NoCashBook@");
		}

		// Currency
		int currencyId = request.getCurrencyId();
		if(currencyId <= 0) {
			// TODO: Validate if currency with `paymentTypeAllocation`
			currencyId = salesOrder.getC_Currency_ID();
		}
		MCurrency currency = MCurrency.get(Env.getCtx(), currencyId);
		if (currency == null || currency.getC_Currency_ID() <= 0) {
			throw new AdempiereException("@C_Currency_ID@ @NotFound@");
		}

		//	Amount
		BigDecimal paymentAmount = NumberManager.getBigDecimalFromString(
			request.getAmount()
		);
		if(paymentAmount == null || paymentAmount.compareTo(Env.ZERO) == 0) {
			throw new AdempiereException("@PayAmt@ @NotFound@");
		}
		paymentAmount = paymentAmount.setScale(currency.getStdPrecision(), RoundingMode.HALF_UP);

		//	Throw if not exist conversion
		ConvertUtil.validateConversion(
			salesOrder,
			currencyId,
			pointOfSalesDefinition.get_ValueAsInt(I_C_ConversionType.COLUMNNAME_C_ConversionType_ID),
			TimeManager.getDate()
		);
		//	
		MPayment payment = new MPayment(Env.getCtx(), 0, transactionName);
		payment.setIsReceipt(!request.getIsRefund());
		payment.setC_BankAccount_ID(pointOfSalesDefinition.getC_BankAccount_ID());

		//	Payment Method
		int paymentMethodId = request.getPaymentMethodId();
		if (paymentMethodId <= 0) {
			paymentMethodId = paymentTypeAllocation.get_ValueAsInt(I_C_PaymentMethod.COLUMNNAME_C_PaymentMethod_ID);
		}
		// Set Online Payment
		payment.setIsOnline(
			paymentTypeAllocation.get_ValueAsBoolean("IsOnline")
		);
		payment.setC_PaymentMethod_ID(paymentMethodId);

		//	Document Type
		PaymentManagement.setDocumentType(
			pointOfSalesDefinition,
			payment,
			paymentTypeAllocation,
			false,
			false,
			transactionName
		);

		payment.setAD_Org_ID(salesOrder.getAD_Org_ID());
		payment.setDateTrx(salesOrder.getDateOrdered());
		payment.setDateAcct(salesOrder.getDateAcct());
		payment.setTenderType(tenderType);
		Timestamp date = TimeManager.getTimestampFromProtoTimestamp(
				request.getPaymentDate()
		);
		Timestamp accountingDate = TimeManager.getTimestampFromProtoTimestamp(
				request.getPaymentAccountDate()
		);
		if(date != null) {
			date = TimeUtil.getDay(date);
		} else {
			date = TimeManager.getDate();
		}
		if(accountingDate != null) {
			accountingDate = TimeUtil.getDay(accountingDate);
		} else {
			accountingDate = TimeManager.getDate();
		}
		setDateFromTenderType(payment, tenderType, date, accountingDate);
		 // Description
		payment.setDescription(
			Optional.of(
				request.getDescription()
			).orElse(
				salesOrder.getDescription()
			)
		);
        payment.setC_BPartner_ID (salesOrder.getC_BPartner_ID());
        payment.setC_Currency_ID(currencyId);
        payment.setC_POS_ID(pointOfSalesDefinition.getC_POS_ID());
        if(salesOrder.getSalesRep_ID() > 0) {
        	payment.set_ValueOfColumn("CollectingAgent_ID", salesOrder.getSalesRep_ID());
        }
        if(pointOfSalesDefinition.get_ValueAsInt(I_C_ConversionType.COLUMNNAME_C_ConversionType_ID) > 0) {
        	payment.setC_ConversionType_ID(pointOfSalesDefinition.get_ValueAsInt(I_C_ConversionType.COLUMNNAME_C_ConversionType_ID));
        }
        payment.setPayAmt(paymentAmount);
        //	Order Reference
        payment.setC_Order_ID(salesOrder.getC_Order_ID());
        payment.setDocStatus(MPayment.DOCSTATUS_Drafted);
		if(!Util.isEmpty(request.getDescription())) {
			payment.setDescription(request.getDescription());
		} else {
			int invoiceId = salesOrder.getC_Invoice_ID();
			if(invoiceId > 0) {
				MInvoice invoice = new MInvoice(Env.getCtx(), payment.getC_Invoice_ID(), transactionName);
				payment.setDescription(Msg.getMsg(Env.getCtx(), "Invoice No ") + invoice.getDocumentNo());
			} else {
				payment.setDescription(Msg.getMsg(Env.getCtx(), "Order No ") + salesOrder.getDocumentNo());
			}
		}
		switch (tenderType) {
			case MPayment.TENDERTYPE_Check:
				payment.setCheckNo(request.getReferenceNo());
				break;
			case MPayment.TENDERTYPE_DirectDebit:
				payment.setR_PnRef(request.getReferenceNo());
				if (request.getCardProviderId() > 0) {
					payment.set_ValueOfColumn("C_CardProvider_ID", request.getCardProviderId());
				}
				if (request.getCardId() > 0) {
					payment.set_ValueOfColumn("C_Card_ID", request.getCardId());
				}
				break;
			case MPayment.TENDERTYPE_CreditCard:
				payment.setR_PnRef(request.getReferenceNo());
				if (!Util.isEmpty(request.getCreditCardTypeValue(), true)) {
					payment.setCreditCardType(
						request.getCreditCardTypeValue()
					);
				}
				if (!Util.isEmpty(request.getCreditCardNumber(), true)) {
					payment.setCreditCardNumber(
						request.getCreditCardNumber()
					);
				}
				if (!Util.isEmpty(request.getCreditCardVerificationValue(), true)) {
					payment.setCreditCardVV(
						request.getCreditCardVerificationValue()
					);
				}
				payment.setCreditCardExpMM(
					request.getCreditCardExpirityMonth()
				);
				payment.setCreditCardExpYY(
					request.getCreditCardExpirityYear()
				);
				if (request.getCardProviderId() > 0) {
					payment.set_ValueOfColumn("C_CardProvider_ID", request.getCardProviderId());
				}
				if (request.getCardId() > 0) {
					payment.set_ValueOfColumn("C_Card_ID", request.getCardId());
				}
				break;
			case MPayment.TENDERTYPE_MobilePaymentInterbank:
            case MPayment.TENDERTYPE_Zelle:
                payment.setR_PnRef(request.getReferenceNo());
				break;
            case MPayment.TENDERTYPE_CreditMemo:
				payment.setR_PnRef(request.getReferenceNo());
				payment.setDocumentNo(request.getReferenceNo());
				payment.setCheckNo(request.getReferenceNo());
				payment.set_ValueOfColumn(
					ColumnsAdded.COLUMNNAME_ECA14_Invoice_Reference_ID,
					request.getInvoiceId()
				);
				break;
			// Gift Card
			case "G":
				if (payment.get_ColumnIndex(ColumnsAdded.COLUMNNAME_ECA14_GiftCard_ID) >= 0) {
					if (payment.isReceipt()) {
						GiftCardManagement.processingGiftCard(
							request.getGiftCardId()
						);
					}
					payment.setR_PnRef(request.getReferenceNo());
					payment.set_ValueOfColumn(
						ColumnsAdded.COLUMNNAME_ECA14_GiftCard_ID,
						request.getGiftCardId()
					);
				}
				break;
			default:
				payment.setDescription(request.getDescription());
				break;
		}
		//	Set Bank Id
		if(request.getBankId() > 0) {
			payment.set_ValueOfColumn(MBank.COLUMNNAME_C_Bank_ID, request.getBankId());
		}
		//	Customer Bank Account
		if(request.getCustomerBankAccountId() > 0) {
			payment.setC_BP_BankAccount_ID(request.getCustomerBankAccountId());
		}
		//	Validate reference
		if(!Util.isEmpty(request.getReferenceNo(), true)) {
			payment.setDocumentNo(request.getReferenceNo());
			payment.addDescription(request.getReferenceNo());
		}
		//	Installment Option (Cuotas)
		InstallmentManagement.setInstallmentOption(payment, request.getInstallmentOptionId(), transactionName);
		CashUtil.setCurrentDate(payment);
		if(Util.isEmpty(payment.getDocumentNo(), true)) {
			String value = DB.getDocumentNo(payment.getC_DocType_ID(), transactionName, false, payment);
			if (!Util.isEmpty(value, true)) {
				payment.setDocumentNo(value);
			}
		}
		//	
		if(request.getInvoiceReferenceId() > 0) {
			payment.set_ValueOfColumn(ColumnsAdded.COLUMNNAME_ECA14_Invoice_Reference_ID, request.getInvoiceReferenceId());
		}
		if(paymentTypeAllocation.get_ValueAsInt(I_C_Payment.COLUMNNAME_C_CardProvider_ID) > 0) {
			payment.setC_CardProvider_ID(paymentTypeAllocation.get_ValueAsInt(I_C_Payment.COLUMNNAME_C_CardProvider_ID));
		}
		payment.saveEx(transactionName);
		return payment;
	}

	private static void setDateFromTenderType(MPayment payment, String tenderType, Timestamp dateTrx, Timestamp dateAcct) {
		if(tenderType.equals(MPayment.TENDERTYPE_CreditCard)
				|| tenderType.equals(MPayment.TENDERTYPE_DirectDebit)
				|| tenderType.equals(MPayment.TENDERTYPE_MobilePaymentInterbank)
				|| tenderType.equals(MPayment.TENDERTYPE_Zelle)) {
			payment.setDateAcct(dateAcct);
			payment.setDateTrx(dateTrx);
		}
	}

}
