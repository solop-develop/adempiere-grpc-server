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
package org.spin.pos.service.order;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.adempiere.core.domains.models.I_C_Order;
import org.adempiere.core.domains.models.I_C_OrderLine;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MDocType;
import org.compiere.model.MInOut;
import org.compiere.model.MInvoice;
import org.compiere.model.MOrder;
import org.compiere.model.MOrderLine;
import org.compiere.model.MPOS;
import org.compiere.model.Query;
import org.compiere.util.Env;
import org.compiere.util.Trx;
import org.compiere.util.Util;
import org.spin.pos.service.pos.POS;
import org.spin.pos.util.ColumnsAdded;

/**
 * This class was created for return a order by product
 * @author Yamel Senih, ysenih@erpya.com , http://www.erpya.com
 */
public class ReturnSalesOrder {

	/**
	 * Create a Return order and cancel all payments
	 * @param posId
	 * @param sourceOrderId
	 * @param salesRepresentativeId
	 * @param copyLines
	 * @param description
	 * @return
	 */
	public static MOrder createRMAFromOrder(int posId, int sourceOrderId, int salesRepresentativeId, boolean copyLines, String description) {
		MPOS pos = POS.validateAndGetPOS(posId, true);

		if(sourceOrderId <= 0) {
			throw new AdempiereException("@C_Order_ID@ @NotFound@");
		}
		MOrder sourceOrder = new MOrder(Env.getCtx(), sourceOrderId, null);
		//	Validate source document
		RMAUtil.validateSourceOrderForReturn(sourceOrder);
		//	Reuse the open return of the order, an order created from a RMA (exchange) is not a return
		MOrder returnOrder = new Query(
			Env.getCtx(),
			I_C_Order.Table_Name,
			"DocStatus = 'DR' AND " + ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID + " = ? "
				+ "AND " + RMAUtil.WHERE_IS_NOT_ORDER_FROM_RMA,
			null
		)
			.setParameters(sourceOrderId)
			.setClient_ID()
			.first()
		;
		if(returnOrder != null) {
			return returnOrder;
		}
		AtomicReference<MOrder> orderReference = new AtomicReference<MOrder>();
		Trx.run(transactionName -> {
			MOrder targetOrder = RMAUtil.copyRMAFromOrder(pos, sourceOrder, transactionName);
			if(salesRepresentativeId > 0) {
				targetOrder.setSalesRep_ID(salesRepresentativeId);
			}
			if(!Util.isEmpty(description)) {
				targetOrder.setDescription(description);
			}
			targetOrder.saveEx();
			if(copyLines) {
				RMAUtil.copyRMALinesFromOrder(sourceOrder, targetOrder, transactionName);
			}
			orderReference.set(targetOrder);
		});
		return orderReference.get();
	}

	public static MOrderLine updateRMALine(int rmaLineId, BigDecimal quantity, String descrption) {
		AtomicReference<MOrderLine> returnOrderReference = new AtomicReference<MOrderLine>();
		Trx.run(transactionName -> {
			MOrderLine rmaLine = new MOrderLine(Env.getCtx(), rmaLineId, transactionName);
			if(rmaLine.getC_OrderLine_ID() <= 0) {
				throw new AdempiereException("@M_RMALine_ID@ @NotFound@");
			}
			MOrder rma = new MOrder(Env.getCtx(), rmaLine.getC_Order_ID(), transactionName);
			//	Validate return document
			RMAUtil.validateOpenReturnOrder(rma);
			MOrderLine sourcerOrderLine = new MOrderLine(Env.getCtx(), rmaLine.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_OrderLine_ID), transactionName);
			if(sourcerOrderLine.getC_OrderLine_ID() <= 0) {
				throw new AdempiereException("@" + ColumnsAdded.COLUMNNAME_ECA14_Source_OrderLine_ID + "@ @NotFound@");
			}
			if(quantity != null) {
				BigDecimal returnableQuantity = RMAUtil.getReturnableSourceQuantity(sourcerOrderLine, transactionName);
				BigDecimal availableQuantity = RMAUtil.getAvailableQuantityForReturn(sourcerOrderLine.getC_OrderLine_ID(), rmaLineId, returnableQuantity, quantity);
				if(availableQuantity.compareTo(Env.ZERO) > 0) {
					//	Update order quantity
					OrderUtil.updateUomAndQuantity(rmaLine, rmaLine.getC_UOM_ID(), availableQuantity);
				} else {
					BigDecimal returnedQuantity = RMAUtil.getReturnedQuantityExcludeRMA(sourcerOrderLine.getC_OrderLine_ID(), rmaLineId);
					throw new AdempiereException(
						getQuantityNotAvailableMessage(sourcerOrderLine, returnableQuantity, returnedQuantity)
					);
				}
			}
			if(descrption != null) {
				rmaLine.setDescription(descrption);
				rmaLine.saveEx(transactionName);
			}
			returnOrderReference.set(rmaLine);
		});
		return returnOrderReference.get();
	}

    /**
     * Create a RMA Line from Order
     * @param rmaId
     * @param sourceOrderLineId
     * @param quantity
     * @param descrption
     * @return
     */
    public static MOrderLine createRMALineFromOrder(int rmaId, int sourceOrderLineId, BigDecimal quantity, String descrption) {
    	if(rmaId <= 0) {
			throw new AdempiereException("@M_RMA_ID@ @NotFound@");
		}
		//	Validate Product and charge
		if(sourceOrderLineId <= 0) {
			throw new AdempiereException("@C_OrderLine_ID@ @NotFound@");
		}
		AtomicReference<MOrderLine> returnOrderReference = new AtomicReference<MOrderLine>();
		Trx.run(transactionName -> {
			MOrder rma = new MOrder(Env.getCtx(), rmaId, transactionName);
			//	Validate return document
			RMAUtil.validateOpenReturnOrder(rma);
			MOrderLine sourcerOrderLine = new MOrderLine(Env.getCtx(), sourceOrderLineId, transactionName);
			Optional<MOrderLine> maybeOrderLine = Arrays.asList(rma.getLines(true, null))
				.parallelStream()
				.filter(rmaLineTofind -> rmaLineTofind.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_OrderLine_ID) == sourceOrderLineId)
				.findFirst()
			;
			BigDecimal returnableQuantity = RMAUtil.getReturnableSourceQuantity(sourcerOrderLine, transactionName);
			BigDecimal availableQuantity = RMAUtil.getAvailableQuantityForReturn(sourcerOrderLine.getC_OrderLine_ID(), returnableQuantity, quantity);
			if(maybeOrderLine.isPresent()) {
				MOrderLine rmaLine = maybeOrderLine.get();
				//	Set Quantity
				BigDecimal quantityToOrder = quantity;
				if(quantity == null) {
					quantityToOrder = rmaLine.getQtyEntered();
					quantityToOrder = quantityToOrder.add(Env.ONE);
				}
    			if(availableQuantity.compareTo(Env.ZERO) > 0) {
    				//	Update order quantity
    				OrderUtil.updateUomAndQuantity(rmaLine, rmaLine.getC_UOM_ID(), availableQuantity);
    				returnOrderReference.set(rmaLine);
    			} else {
    				throw new AdempiereException(
    					getQuantityNotAvailableMessage(sourcerOrderLine, returnableQuantity, RMAUtil.getReturnedQuantity(sourcerOrderLine.getC_OrderLine_ID()))
    				);
    			}
			} else {
				if(availableQuantity.compareTo(Env.ZERO) > 0) {
		        	MOrderLine rmaLine = RMAUtil.copyRMALineFromOrder(rma, sourcerOrderLine, transactionName);
		        	Optional.ofNullable(descrption).ifPresent(rmaLine::setDescription);
		        	OrderUtil.updateUomAndQuantity(rmaLine, rmaLine.getC_UOM_ID(), availableQuantity);
		        	returnOrderReference.set(rmaLine);
    			} else {
    				throw new AdempiereException(
    					getQuantityNotAvailableMessage(sourcerOrderLine, returnableQuantity, RMAUtil.getReturnedQuantity(sourcerOrderLine.getC_OrderLine_ID()))
    				);
    			}
			}
		});
		return returnOrderReference.get();
	}

	/**
	 * Add to the RMA all the lines of its source order with quantity pending to return, in one transaction:
	 * a line already in the RMA is raised to the whole pending quantity, a missing one is created with it
	 * @param rmaId
	 */
	public static void createRMALinesFromOrder(int rmaId) {
		if(rmaId <= 0) {
			throw new AdempiereException("@M_RMA_ID@ @NotFound@");
		}
		Trx.run(transactionName -> {
			MOrder rma = new MOrder(Env.getCtx(), rmaId, transactionName);
			//	Validate return document
			RMAUtil.validateOpenReturnOrder(rma);
			int sourceOrderId = rma.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID);
			if(sourceOrderId <= 0) {
				throw new AdempiereException("@C_Order_ID@ @NotFound@");
			}
			List<MOrderLine> rmaLines = Arrays.asList(rma.getLines(true, null));
			new Query(Env.getCtx(), I_C_OrderLine.Table_Name, I_C_OrderLine.COLUMNNAME_C_Order_ID + " = ?", transactionName)
				.setParameters(sourceOrderId)
				.setClient_ID()
				.setOrderBy(I_C_OrderLine.COLUMNNAME_Line)
				.<MOrderLine>list()
				.forEach(sourceOrderLine -> {
					BigDecimal returnableQuantity = RMAUtil.getReturnableSourceQuantity(sourceOrderLine, transactionName);
					Optional<MOrderLine> maybeRmaLine = rmaLines.stream()
						.filter(rmaLine -> rmaLine.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_OrderLine_ID) == sourceOrderLine.getC_OrderLine_ID())
						.findFirst()
					;
					if(maybeRmaLine.isPresent()) {
						MOrderLine rmaLine = maybeRmaLine.get();
						//	Pending quantity without this line, it is the whole quantity this line can return
						BigDecimal availableQuantity = RMAUtil.getAvailableQuantityForReturn(
							sourceOrderLine.getC_OrderLine_ID(), rmaLine.getC_OrderLine_ID(), returnableQuantity, returnableQuantity
						);
						if(availableQuantity.signum() > 0 && availableQuantity.compareTo(rmaLine.getQtyEntered()) != 0) {
							rmaLine.set_TrxName(transactionName);
							OrderUtil.updateUomAndQuantity(rmaLine, rmaLine.getC_UOM_ID(), availableQuantity);
						}
						return;
					}
					BigDecimal availableQuantity = RMAUtil.getAvailableQuantityForReturn(
						sourceOrderLine.getC_OrderLine_ID(), returnableQuantity, returnableQuantity
					);
					if(availableQuantity.signum() > 0) {
						MOrderLine rmaLine = RMAUtil.copyRMALineFromOrder(rma, sourceOrderLine, transactionName);
						OrderUtil.updateUomAndQuantity(rmaLine, rmaLine.getC_UOM_ID(), availableQuantity);
					}
				})
			;
		});
	}

	/**
	 * Message when the quantity to return is not available: no quantity left to return of the source line,
	 * otherwise the requested quantity is not valid
	 * @param sourceOrderLine
	 * @param returnableQuantity
	 * @param returnedQuantity
	 * @return
	 */
	private static String getQuantityNotAvailableMessage(MOrderLine sourceOrderLine, BigDecimal returnableQuantity, BigDecimal returnedQuantity) {
		BigDecimal pendingQuantity = RMAUtil.getPendingQuantityToReturn(returnableQuantity, returnedQuantity);
		if (pendingQuantity.signum() <= 0) {
			return RMAUtil.getNoQuantityToReturnMessage(sourceOrderLine, returnableQuantity, returnedQuantity);
		}
		return "@QtyInsufficient@";
	}

	/**
	 * Process a RMA
	 * @param rmaId
	 * @param documentAction
	 * @see {@link ReverseSalesTransaction#processReverseSalesOrder} method
	 * @return
	 */
	public static MOrder processRMA(int rmaId, int posId, String documentAction, String description, int manualDocumentTypeId, String manualInvoiceDocumentNo, String manualShipmentDocumentNo, String manualMovementDocumentNo) {
		MPOS pos = POS.validateAndGetPOS(posId, true);

		if(rmaId <= 0) {
			throw new AdempiereException("@FillMandatory@ @M_RMA_ID@");
		}
		if(Util.isEmpty(documentAction)) {
			throw new AdempiereException("@DocAction@ @IsMandatory@");
		}
		if(!documentAction.equals(MInOut.ACTION_Complete)
			&& !documentAction.equals(MInOut.ACTION_Close)
			&& !documentAction.equals(MInOut.ACTION_Reverse_Accrual)
			&& !documentAction.equals(MInOut.ACTION_Reverse_Correct)
		) {
			throw new AdempiereException("@DocAction@ @Invalid@");
		}

		AtomicReference<MOrder> rmaReference = new AtomicReference<MOrder>();
		Trx.run(transactionName -> {
			MOrder returnOrder = RMAUtil.validateAndGetRMA(rmaId, transactionName);
			//	Wait for a concurrent process of the same return order (double click or retry)
			RMAUtil.lockAndReload(returnOrder, transactionName);
			if(returnOrder.isProcessed()) {
				throw new AdempiereException("@M_RMA_ID@ @Processed@");
			}

			if (manualDocumentTypeId > 0) {
				// To change IsManualDocument on RMA by Document type, must be set before reading the flag below
				MDocType manualDocType = MDocType.get(Env.getCtx(), manualDocumentTypeId);
				if (manualDocType != null && manualDocType.getC_DocType_ID() > 0
						&& manualDocType.get_ValueAsBoolean("IsGenerateManualDocument")) {
					RMAUtil.validateDocumentTypeChange(returnOrder, manualDocumentTypeId);
					returnOrder.setC_DocTypeTarget_ID(manualDocumentTypeId);
					returnOrder.saveEx(transactionName);
				}
			}
			final boolean isManualReturnOrder = returnOrder.get_ValueAsBoolean(ColumnsAdded.COLUMNNAME_IsManualDocument);
			/*
			final int sourceOrderId = returnOrder.get_ValueAsInt(ColumnsAdded.COLUMNNAME_ECA14_Source_Order_ID);
			MOrder salesOrder = OrderUtil.validateAndGetOrder(sourceOrderId, transactionName);
			final boolean isManualSalesOrder = salesOrder.get_ValueAsBoolean(ColumnsAdded.COLUMNNAME_IsManualDocument);
			if (isManualSalesOrder != isManualReturnOrder) {
				throw new AdempiereException(
					"@M_RMA_ID@ (" + returnOrder.getDocumentNo() + ") @IsManualDocument@:" + BooleanManager.getBooleanToTranslated(isManualReturnOrder)
					+ " | " +
					"@C_Order_ID@ (" + salesOrder.getDocumentNo() + ") @IsManualDocument@:" + BooleanManager.getBooleanToTranslated(isManualSalesOrder)
				);
			}
			*/
			if (isManualReturnOrder) {
				returnOrder.set_ValueOfColumn("ManualInvoiceDocumentNo", manualInvoiceDocumentNo);
				returnOrder.set_ValueOfColumn("ManualShipmentDocumentNo", manualShipmentDocumentNo);
				// salesOrder.set_ValueOfColumn("ManualMovementDocumentNo", manualMovementDocumentNo);
				returnOrder.saveEx(transactionName);
			}

			Optional.ofNullable(description).ifPresent(returnOrder::addDescription);

			if (!returnOrder.processIt(documentAction)) {
				throw new AdempiereException("@ProcessFailed@ :" + returnOrder.getProcessMsg());
			}
			returnOrder.saveEx(transactionName);

			//	Generate Return
			RMAUtil.generateReturnFromRMA(returnOrder, transactionName);
			//	Generate Credit Memo
			MInvoice creditMemo = RMAUtil.generateCreditMemoFromRMA(returnOrder, transactionName);
			if (creditMemo != null) {
				OrderManagement.createPaymentInZeroForCreditMemo(creditMemo, returnOrder.get_ID(), pos, transactionName);
				OrderManagement.processPayments(returnOrder, pos, true, transactionName);
			}

			if(!returnOrder.processIt(MOrder.DOCACTION_Close)) {
				throw new AdempiereException("@ProcessFailed@ :" + returnOrder.getProcessMsg());
			}
			returnOrder.saveEx(transactionName);
			rmaReference.set(returnOrder);
		});
		return rmaReference.get();
	}

}
