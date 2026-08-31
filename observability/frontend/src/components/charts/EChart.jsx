import ReactEChartsCore from 'echarts-for-react/lib/core';
import echarts from '../../lib/echarts';

export default function EChart(props) {
  return <ReactEChartsCore {...props} echarts={echarts} />;
}
