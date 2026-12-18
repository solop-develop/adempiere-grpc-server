package org.spin.pos.service.customer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.adempiere.core.domains.models.I_C_BPartner;
import org.adempiere.core.domains.models.I_C_POS;
import org.adempiere.exceptions.AdempiereException;
import org.compiere.model.MBPartnerLocation;
import org.compiere.model.MColumn;
import org.compiere.model.MCountry;
import org.compiere.model.MTable;
import org.compiere.model.MUser;
import org.compiere.model.PO;
import org.compiere.model.Query;
import org.compiere.util.Env;
import org.compiere.util.Util;
import org.spin.backend.grpc.pos.AddressRequest;
import org.spin.pos.util.ColumnsAdded;
import org.spin.service.grpc.util.value.ValueManager;

import com.google.protobuf.Value;

public class CustomerUtil {

	/**
	 * 
	 * @param businessPartnerLocation
	 * @param transactionName
	 * @return
	 * @return MUser
	 */
	public static MUser getOfBusinessPartnerLocation(MBPartnerLocation businessPartnerLocation, String transactionName) {
		return new Query(
			businessPartnerLocation.getCtx(),
			MUser.Table_Name,
			"C_BPartner_Location_ID = ?",
			transactionName
		)
			.setParameters(businessPartnerLocation.getC_BPartner_Location_ID())
			.first()
		;
	}


	/**
	 * Get reference from column name and table
	 * @param tableId
	 * @param columnName
	 * @return
	 */
	private static int getReferenceId(int tableId, String columnName) {
		MColumn column = MTable.get(Env.getCtx(), tableId).getColumn(columnName);
		if(column == null) {
			return -1;
		}
		return column.getAD_Reference_ID();
	}

	/**
	 * Set additional attributes
	 * @param entity
	 * @param attributes
	 * @return void
	 */
	public static void setAdditionalAttributes(PO entity, Map<String, Value> attributes) {
		if(attributes != null) {
			attributes.keySet().forEach(key -> {
				Value attribute = attributes.get(key);
				int referenceId = getReferenceId(entity.get_Table_ID(), key);
				Object value = null;
				if(referenceId > 0) {
					value = ValueManager.getObjectFromProtoValue(
						attribute,
						referenceId
					);
				} 
				if(value == null) {
					value = ValueManager.getObjectFromProtoValue(
						attribute
					);
				}
				entity.set_ValueOfColumn(key, value);
			});
		}
	}

	/**	POS Business Partner Template table	*/
	public static final String TABLE_NAME_POS_BP_TEMPLATE = "C_POSBPTemplate";

	/**
	 * Get the active POS Business Partner Template of a business partner for a POS
	 * @param posId
	 * @param businessPartnerId
	 * @return PO or null when it does not exist
	 */
	public static PO getPOSCustomerTemplate(int posId, int businessPartnerId) {
		if (posId <= 0 || businessPartnerId <= 0) {
			return null;
		}
		if (MTable.getTable_ID(TABLE_NAME_POS_BP_TEMPLATE) <= 0) {
			return null;
		}
		return new Query(
			Env.getCtx(),
			TABLE_NAME_POS_BP_TEMPLATE,
			I_C_POS.COLUMNNAME_C_POS_ID + " = ? AND " + I_C_BPartner.COLUMNNAME_C_BPartner_ID + " = ?",
			null
		)
			.setParameters(posId, businessPartnerId)
			.setClient_ID()
			.setOnlyActiveRecords(true)
			.first()
		;
	}

	/**
	 * Is the address mandatory for customers created with this POS Business Partner Template
	 * @param posCustomerTemplate
	 * @return true when the column exists and is checked
	 */
	public static boolean isAddressMandatory(PO posCustomerTemplate) {
		if (posCustomerTemplate == null || posCustomerTemplate.get_ColumnIndex(ColumnsAdded.COLUMNNAME_IsAddressMandatory) < 0) {
			return false;
		}
		return posCustomerTemplate.get_ValueAsBoolean(ColumnsAdded.COLUMNNAME_IsAddressMandatory);
	}

	/**
	 * Validate that every address has the data required to create a customer with a mandatory address:
	 * address 1, city, country and region (when the country has regions)
	 * @param addresses
	 * @throws AdempiereException with the missing fields
	 */
	public static void validateMandatoryAddresses(List<AddressRequest> addresses) {
		if (addresses == null || addresses.isEmpty()) {
			// e.g. "Llenar campos obligatorios: Localización / Dirección"
			throw new AdempiereException("@FillMandatory@ @C_Location_ID@");
		}
		addresses.forEach(address -> {
			List<String> missingFields = new ArrayList<>();
			if (address.getCountryId() <= 0) {
				missingFields.add("@C_Country_ID@");
			}
			if (Util.isEmpty(address.getAddress1(), true)) {
				missingFields.add("@Address1@");
			}
			if (address.getCityId() <= 0 && Util.isEmpty(address.getCityName(), true)) {
				missingFields.add("@City@");
			}
			if (address.getCountryId() > 0 && address.getRegionId() <= 0) {
				MCountry country = MCountry.get(Env.getCtx(), address.getCountryId());
				if (country != null && country.isHasRegion()) {
					// use the region name of the country (e.g. "Departamento") when it is defined
					String regionLabel = country.getRegionName();
					if (Util.isEmpty(regionLabel, true)) {
						regionLabel = "@C_Region_ID@";
					}
					missingFields.add(regionLabel);
				}
			}
			if (!missingFields.isEmpty()) {
				// e.g. "Localización / Dirección - Llenar campos obligatorios: Dirección 1, Ciudad, Departamento"
				throw new AdempiereException(
					"@C_Location_ID@ - @FillMandatory@" + String.join(", ", missingFields)
				);
			}
		});
	}

}
